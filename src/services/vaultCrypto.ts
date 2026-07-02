import { registerPlugin } from '@capacitor/core';

/**
 * Antarmuka TypeScript untuk plugin native VaultCrypto.
 *
 * KONTRAK KEAMANAN:
 *  - Plugin TIDAK PERNAH mengembalikan DEK / KEK / master password ke JS.
 *  - JS hanya menerima blob terbungkus (untuk disimpan) + status.
 *  - `sqlcipherKeyHex` diserahkan langsung ke layer DB native (SQLCipher) dan
 *    sebaiknya TIDAK ditahan di state React; pakai sekali lalu buang.
 */
export interface SetupResult {
  salt: string;            // base64 — disimpan
  wrapPw: string;          // base64 — DEK terbungkus KEK (tag GCM = verifier)
  sqlcipherKeyHex: string; // hex — dipakai sekali untuk membuat DB
  kdf: string;             // "argon2id$m=65536,t=3,p=1" atau "pbkdf2-sha256$i=600000"
}

export interface UnlockResult {
  ok: true;
  sqlcipherKeyHex: string;
}

export interface ChangePasswordResult {
  salt: string;
  wrapPw: string;
  kdf: string;
}

export interface MigrateResult {
  salt: string;
  wrapPw: string;
  kdf: string;
  rekeyToHex: string;      // dipakai DB helper untuk PRAGMA rekey
}

export interface VaultCryptoPlugin {
  /** Buat vault baru dari master password. */
  setupVault(opts: { password: string }): Promise<SetupResult>;

  /** Buka via master password. Reject "invalid_password" bila salah. */
  unlockWithPassword(opts: {
    password: string;
    salt: string;
    wrapPw: string;
    kdf: string;
  }): Promise<UnlockResult>;

  /** Aktifkan biometrik (vault harus terbuka). Memicu BiometricPrompt. */
  enableBiometric(): Promise<{ wrapBio: string }>;

  /** Buka via biometrik. Reject "biometric_key_invalidated" bila hangus. */
  unlockWithBiometric(opts: { wrapBio: string }): Promise<UnlockResult>;

  /** Ganti password — hanya membungkus ulang DEK (murah). */
  changePassword(opts: { newPassword: string }): Promise<ChangePasswordResult>;

  /** Kunci vault: zeroize DEK di memori native. */
  lock(): Promise<{ locked: true }>;

  isUnlocked(): Promise<{ unlocked: boolean }>;

  /** True hanya bila ada penanda instalasi v2.0 nyata (prefs lama "MY_SHARED_PREF"). */
  detectV2(): Promise<{ isV2: boolean }>;

  /** Buat kunci pemulihan (vault harus terbuka). Tampilkan ke pengguna sekali. */
  createRecoveryKey(): Promise<{ recoveryKey: string; salt: string; wrap: string; kdf: string }>;
  /** Buka vault dengan kunci pemulihan. */
  unlockWithRecovery(opts: { recoveryKey: string; salt: string; wrap: string; kdf: string }): Promise<UnlockResult>;
  /** Hapus total vault (tak bisa dibatalkan). */
  wipeVault(): Promise<{ ok: true }>;

  /** Migrasi vault v2.0 (kunci = password mentah) → skema DEK acak. */
  migrateFromV2(opts: { oldMasterPassword: string }): Promise<MigrateResult>;
}

export const VaultCrypto = registerPlugin<VaultCryptoPlugin>('VaultCrypto');
