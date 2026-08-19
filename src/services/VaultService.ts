import { Preferences } from '@capacitor/preferences';
import { App as CapacitorApp } from '@capacitor/app';
import { VaultCrypto } from './vaultCrypto';
import { LocalBackup, BackupState } from './localBackup';
import { Db } from './db';

/**
 * VaultService — orkestrasi tingkat tinggi di sisi JS.
 *
 * Tanggung jawab:
 *  - Menyimpan HANYA blob non-rahasia (salt, wrapPw, wrapBio, flag) via Preferences.
 *  - Mengelola siklus unlock/lock + AUTO-LOCK (idle timer + background).
 *  - Menjalankan migrasi dari vault v2.0 lama.
 *
 * Yang TIDAK PERNAH disimpan/ditahan di sini: master password, DEK, KEK,
 * sqlcipherKeyHex (diteruskan langsung ke layer DB lalu dibuang).
 *
 * Catatan: Preferences di Capacitor = SharedPreferences. Aman menyimpan blob
 * terbungkus di sini karena tanpa master password / biometrik blob tak berguna —
 * berbeda total dengan v2.0 yang menyimpan password mentah.
 */

const KEYS = {
  salt: 'vault.salt',
  wrapPw: 'vault.wrapPw',
  wrapBio: 'vault.wrapBio',
  kdf: 'vault.kdf',
  setupDone: 'vault.setupDone',
  migratedV2: 'vault.migratedV2',
  lastBackup: 'vault.lastBackup',
  lastBackupStatus: 'vault.lastBackupStatus',
  autoBackup: 'vault.autoBackup',
  autoBackupHours: 'vault.autoBackupHours',
  recSalt: 'vault.recSalt',
  recWrap: 'vault.recWrap',
  recKdf: 'vault.recKdf',
} as const;

// Old v2.0 prefs (untuk migrasi)
const V2 = { prefsFile: 'MY_SHARED_PREF', passwordKey: 'password' };

const DEFAULT_AUTOLOCK_MS = 90_000; // 90 dtk idle → lock

type UnlockListener = (unlocked: boolean) => void;

class VaultServiceImpl {
  private autoLockMs = DEFAULT_AUTOLOCK_MS;
  private idleTimer: ReturnType<typeof setTimeout> | null = null;
  private listeners = new Set<UnlockListener>();
  private bound = false;

  // ───────────────── status ─────────────────

  async isSetup(): Promise<boolean> {
    return (await Preferences.get({ key: KEYS.setupDone })).value === '1';
  }

  async hasBiometric(): Promise<boolean> {
    return (await Preferences.get({ key: KEYS.wrapBio })).value != null;
  }

  async isUnlocked(): Promise<boolean> {
    return (await VaultCrypto.isUnlocked()).unlocked;
  }

  onUnlockChange(fn: UnlockListener): () => void {
    this.listeners.add(fn);
    return () => this.listeners.delete(fn);
  }

  private emit(unlocked: boolean) {
    this.listeners.forEach((l) => l(unlocked));
  }

  // ───────────────── setup ─────────────────

  async setup(password: string): Promise<void> {
    const r = await VaultCrypto.setupVault({ password });
    await Preferences.set({ key: KEYS.salt, value: r.salt });
    await Preferences.set({ key: KEYS.wrapPw, value: r.wrapPw });
    await Preferences.set({ key: KEYS.kdf, value: r.kdf });
    await Preferences.set({ key: KEYS.setupDone, value: '1' });
    // r.sqlcipherKeyHex → serahkan ke DB helper untuk CREATE app.db.
    await this.openDatabase(r.sqlcipherKeyHex);
    this.armBindings();
    this.resetIdleTimer();
    this.emit(true);
  }

  // ───────────────── unlock ─────────────────

  async unlockWithPassword(password: string): Promise<void> {
    const salt = (await Preferences.get({ key: KEYS.salt })).value;
    const wrapPw = (await Preferences.get({ key: KEYS.wrapPw })).value;
    const kdf = (await Preferences.get({ key: KEYS.kdf })).value;
    if (!salt || !wrapPw || !kdf) throw new Error('vault_not_setup');
    const r = await VaultCrypto.unlockWithPassword({ password, salt, wrapPw, kdf });
    await this.openDatabase(r.sqlcipherKeyHex);
    this.armBindings();
    this.resetIdleTimer();
    this.emit(true);
  }

  async unlockWithBiometric(): Promise<void> {
    const wrapBio = (await Preferences.get({ key: KEYS.wrapBio })).value;
    if (!wrapBio) throw new Error('biometric_not_enabled');
    try {
      const r = await VaultCrypto.unlockWithBiometric({ wrapBio });
      await this.openDatabase(r.sqlcipherKeyHex);
      this.armBindings();
      this.resetIdleTimer();
      this.emit(true);
    } catch (e: any) {
      if (String(e?.message ?? e).includes('biometric_key_invalidated')) {
        // Sidik jari baru / reset → buang wrapBio, paksa unlock password.
        await Preferences.remove({ key: KEYS.wrapBio });
      }
      throw e;
    }
  }

  // ───────────────── biometrik ─────────────────

  async enableBiometric(): Promise<void> {
    if (!(await this.isUnlocked())) throw new Error('vault_locked');
    const r = await VaultCrypto.enableBiometric();
    await Preferences.set({ key: KEYS.wrapBio, value: r.wrapBio });
  }

  async disableBiometric(): Promise<void> {
    await Preferences.remove({ key: KEYS.wrapBio });
  }

  // ───────────────── ganti password ─────────────────

  async changePassword(newPassword: string): Promise<void> {
    const r = await VaultCrypto.changePassword({ newPassword });
    await Preferences.set({ key: KEYS.salt, value: r.salt });
    await Preferences.set({ key: KEYS.wrapPw, value: r.wrapPw });
    await Preferences.set({ key: KEYS.kdf, value: r.kdf });
    // wrapBio tetap valid (DEK tidak berubah). Vault tidak di-reenkripsi.
  }

  // ───────────────── lock & auto-lock ─────────────────

  async lock(): Promise<void> {
    if (this.idleTimer) { clearTimeout(this.idleTimer); this.idleTimer = null; }
    if (this.warnTimer) { clearTimeout(this.warnTimer); this.warnTimer = undefined; }
    this.emitWarn(null);
    await this.closeDatabase();
    await VaultCrypto.lock();
    this.emit(false);
  }

  setAutoLockMs(ms: number) { this.autoLockMs = Math.max(15_000, ms); }

  /** Panggil dari handler interaksi UI untuk menunda auto-lock. */
  notifyActivity() { this.resetIdleTimer(); }

  /** Peringatan pra-lock: cb menerima deadline (ms epoch) atau null (batal). */
  onLockWarning(cb: (deadline: number | null) => void): () => void {
    this.warnListeners.add(cb);
    return () => this.warnListeners.delete(cb);
  }
  private warnListeners = new Set<(d: number | null) => void>();
  private warnTimer: ReturnType<typeof setTimeout> | undefined;
  private emitWarn(d: number | null) { for (const l of this.warnListeners) l(d); }

  private resetIdleTimer() {
    if (this.idleTimer) clearTimeout(this.idleTimer);
    if (this.warnTimer) clearTimeout(this.warnTimer);
    this.emitWarn(null); // interaksi baru → sembunyikan peringatan
    // Jendela peringatan: 1/3 durasi, dijepit 5–20 dtk.
    const warnMs = Math.max(5_000, Math.min(20_000, Math.floor(this.autoLockMs / 3)));
    this.warnTimer = setTimeout(() => this.emitWarn(Date.now() + warnMs), this.autoLockMs - warnMs);
    this.idleTimer = setTimeout(() => { void this.lock(); }, this.autoLockMs);
  }

  /**
   * Penjaga picker sistem (T-027). Membuka dialog/picker milik OS — impor
   * CSV/XML, ekspor/impor .strongbox, pemilih folder SAF, dialog aktivasi
   * autofill — membuat app "inactive" sesaat, dan kunci-saat-background
   * menendang pengguna keluar DI TENGAH alur yang mereka mulai sendiri
   * (mis. impor Pocket → tiba-tiba diminta master password lagi).
   * Semantik: satu background BERIKUTNYA diampuni; saat app aktif kembali
   * penjaga otomatis bersih (menutupi kasus pengguna MEMBATALKAN picker,
   * yang tidak memicu event apa pun di sisi web). Batas 2 menit menjaga
   * bila pengguna benar-benar pergi dari dalam picker — lewat itu,
   * kunci-saat-background berlaku normal lagi.
   */
  private pickerUntil = 0;
  expectSystemPicker(maxMs = 120_000): void { this.pickerUntil = Date.now() + maxMs; }

  private armBindings() {
    if (this.bound) return;
    this.bound = true;
    // Lock saat app ke background (mengikuti onPause native) — KECUALI
    // background itu akibat picker sistem yang sengaja dibuka dari dalam app.
    CapacitorApp.addListener('appStateChange', ({ isActive }) => {
      if (isActive) {
        if (this.pickerUntil) { this.pickerUntil = 0; this.resetIdleTimer(); }
        return;
      }
      if (Date.now() < this.pickerUntil) return; // background disengaja (picker)
      void this.lock();
    });
  }

  // ───────────────── migrasi v2.0 ─────────────────

  async needsV2Migration(): Promise<boolean> {
    const migrated = (await Preferences.get({ key: KEYS.migratedV2 })).value === '1';
    if (migrated || (await this.isSetup())) return false;
    // Hanya tawarkan migrasi bila benar-benar ada penanda v2.0 (prefs lama).
    // Tanpa ini, instalasi BARU akan keliru masuk mode migrasi.
    try { return (await VaultCrypto.detectV2()).isV2; } catch { return false; }
  }

  /**
   * Migrasi: butuh master password lama (dibaca dari prefs lama oleh native,
   * atau diminta ke pengguna bila prefs sudah bersih).
   */
  async migrateFromV2(oldMasterPassword: string): Promise<void> {
    const r = await VaultCrypto.migrateFromV2({ oldMasterPassword });
    // DB helper native: buka app.db dgn password lama, lalu PRAGMA rekey ke r.rekeyToHex.
    await this.rekeyDatabase(oldMasterPassword, r.rekeyToHex);
    await Preferences.set({ key: KEYS.salt, value: r.salt });
    await Preferences.set({ key: KEYS.wrapPw, value: r.wrapPw });
    await Preferences.set({ key: KEYS.kdf, value: r.kdf });
    await Preferences.set({ key: KEYS.setupDone, value: '1' });
    await Preferences.set({ key: KEYS.migratedV2, value: '1' });
    // PENTING: hapus password mentah dari prefs v2.0.
    await this.eraseV2Password();
    // Buka DB dgn DEK baru SEBELUM masuk UI terbuka (rekey hanya memakai koneksi
    // sementara lalu menutupnya — tanpa ini, query pertama Dashboard gagal).
    await this.openDatabase(r.rekeyToHex);
    this.emit(true);
  }

  // ───────────────── lupa master password ─────────────────

  /** Buat/perbarui kunci pemulihan. Mengembalikan kunci untuk ditampilkan SEKALI. */
  async createRecoveryKey(): Promise<string> {
    if (!(await this.isUnlocked())) throw new Error('vault_locked');
    const r = await VaultCrypto.createRecoveryKey();
    await Preferences.set({ key: KEYS.recSalt, value: r.salt });
    await Preferences.set({ key: KEYS.recWrap, value: r.wrap });
    await Preferences.set({ key: KEYS.recKdf, value: r.kdf });
    return r.recoveryKey;
  }

  async hasRecoveryKey(): Promise<boolean> {
    return !!(await Preferences.get({ key: KEYS.recWrap })).value;
  }

  /** Hapus prefs kunci pemulihan (mis. setelah restore: DEK berubah → jadi tak valid). */
  private async clearRecoveryPrefs(): Promise<void> {
    await Preferences.remove({ key: KEYS.recSalt });
    await Preferences.remove({ key: KEYS.recWrap });
    await Preferences.remove({ key: KEYS.recKdf });
  }

  /** Buka vault dengan kunci pemulihan (lalu pengguna set master password baru). */
  async unlockWithRecovery(recoveryKey: string): Promise<void> {
    const salt = (await Preferences.get({ key: KEYS.recSalt })).value;
    const wrap = (await Preferences.get({ key: KEYS.recWrap })).value;
    const kdf = (await Preferences.get({ key: KEYS.recKdf })).value;
    if (!salt || !wrap || !kdf) throw new Error('no_recovery_key');
    const r = await VaultCrypto.unlockWithRecovery({ recoveryKey, salt, wrap, kdf });
    await this.openDatabase(r.sqlcipherKeyHex);
    this.emit(true);
  }

  /** Hapus total vault: wipe native + bersihkan SEMUA prefs → kembali ke setup. */
  async resetVault(): Promise<void> {
    try { await this.closeDatabase(); } catch { /* mungkin sudah tertutup */ }
    await VaultCrypto.wipeVault();
    for (const k of Object.values(KEYS)) {
      try { await Preferences.remove({ key: k }); } catch { /* noop */ }
    }
    this.emit(false);
  }

  // ───────────────── sinkronisasi antar-perangkat (folder SAF, tanpa akun) ─────────────────

  /** Cadangkan: pastikan file DB konsisten, lalu timpa berkas sinkron di folder SAF. */
  async backupNow(): Promise<{ time: number }> {
    if (!(await this.isUnlocked())) throw new Error('vault_locked');
    await Db.flush();
    const r = await LocalBackup.syncPush();
    await Preferences.set({ key: KEYS.lastBackup, value: String(r.time) });
    await Preferences.set({ key: KEYS.lastBackupStatus, value: 'ok' });
    return { time: r.time };
  }

  /** Status backup gabungan (WorkManager + run terakhir) untuk UI. */
  async getBackupState(): Promise<BackupState> { return LocalBackup.getBackupState(); }

  async lastBackup(): Promise<number | null> {
    const v = (await Preferences.get({ key: KEYS.lastBackup })).value;
    return v ? Number(v) : null;
  }

  /**
   * Pulihkan dari folder sinkron: kunci vault (tutup DB) → unduh+verifikasi+timpa →
   * blob pembungkus dipulihkan oleh plugin. UI lalu meminta unlock master password
   * (DEK diturunkan ulang dari wrapPw tersinkron). Mendukung perangkat baru.
   */
  async restoreFromSync(): Promise<{ time: number; size: number }> {
    // T-056 — CRASH "app keluar" saat restore: menimpa app.db sementara koneksi
    // SQLCipher masih TERBUKA bisa memicu abort SQLite di level native (SIGABRT)
    // yang TIDAK tertangkap try/catch Kotlin → proses mati. Karena itu DB ditutup
    // LEBIH DULU, baru file ditimpa. (Klaim lama "koneksi lama memegang inode lama"
    // tidak menutup jalur fallback copyTo in-place, dan tetap rapuh saat rename.)
    await this.closeDatabase();
    try {
      const r = await LocalBackup.syncPull();
      await this.clearRecoveryPrefs();   // DEK berubah → kunci pemulihan lama tak valid
      return { time: r.time, size: r.size };
    } finally {
      // DB sudah tertutup → satu-satunya keadaan konsisten adalah TERKUNCI, apa pun
      // hasil syncPull (sukses maupun gagal). Unlock berikutnya membuka DB yang benar.
      await this.lock();
      this.emit(false);
    }
  }

  // ── auto-backup terjadwal ──
  async getAutoBackup(): Promise<{ enabled: boolean; hours: number }> {
    const enabled = (await Preferences.get({ key: KEYS.autoBackup })).value === '1';
    const hours = Number((await Preferences.get({ key: KEYS.autoBackupHours })).value ?? '24');
    return { enabled, hours };
  }
  async setAutoBackup(enabled: boolean, hours = 24): Promise<void> {
    await LocalBackup.setAutoBackup({ enabled, intervalHours: hours });
    await Preferences.set({ key: KEYS.autoBackup, value: enabled ? '1' : '0' });
    await Preferences.set({ key: KEYS.autoBackupHours, value: String(hours) });
  }

  // ── backup file lokal ──
  async exportLocal(): Promise<{ size: number; time: number }> {
    if (!(await this.isUnlocked())) throw new Error('vault_locked');
    await Db.flush();
    const r = await LocalBackup.export({
      filename: `strongbox-backup-${new Date().toISOString().slice(0, 10)}.strongbox`,
    });
    return { size: r.size, time: r.time };
  }
  /** Impor lokal: pilih berkas + timpa DB → baru kunci (UI minta unlock). */
  async importLocal(): Promise<{ size: number }> {
    // Pemilih berkas SAF bisa dibatalkan pengguna → JANGAN kunci lebih dulu,
    // agar pembatalan tidak men-logout. Kunci hanya setelah impor sukses.
    const r = await LocalBackup.import();
    await this.clearRecoveryPrefs();   // DEK berubah → kunci pemulihan lama tak valid
    await this.lock();
    this.emit(false);
    return { size: r.size };
  }

  // ───────────────── jembatan DB (native) ─────────────────
  // Terhubung ke plugin SQLCipher native via modul Db. Kunci (DEK hex) hanya
  // transit satu panggilan; tidak ditahan di state.

  private async openDatabase(sqlcipherKeyHex: string): Promise<void> {
    await Db.open(sqlcipherKeyHex);
  }
  private async closeDatabase(): Promise<void> {
    await Db.close();
  }
  private async rekeyDatabase(oldPw: string, newKeyHex: string): Promise<void> {
    await Db.rekey(oldPw, newKeyHex);
  }
  private async eraseV2Password(): Promise<void> {
    // Hapus entri "password" mentah dari prefs v2.0 (MY_SHARED_PREF).
    // Capacitor Preferences memakai file default; untuk file legacy spesifik,
    // gunakan plugin LegacyPrefs kecil. Di sini kita best-effort via Preferences.
    try { await Preferences.remove({ key: V2.passwordKey }); } catch { /* noop */ }
  }
}

export const VaultService = new VaultServiceImpl();
