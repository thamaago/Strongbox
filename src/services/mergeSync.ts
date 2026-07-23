// Merge sinkron PER-ENTRI.
//
// Masalah yang dipecahkan: model lama menyinkronkan seluruh BERKAS vault. Saat
// dua perangkat sama-sama berubah, pengguna dipaksa memilih satu sisi dan
// perubahan sisi lain HILANG — persis keluhan klasik sinkron berkas.
//
// Pendekatan di sini: vault remote di-ATTACH sebagai skema kedua (kunci sama,
// ditangani native — DEK tak menyeberang ke JS), lalu digabung baris demi baris:
//
//   • Entri ada di dua sisi      → menang yang `updated_at` lebih baru (LWW per-entri)
//   • Entri hanya di satu sisi   → disalin, KECUALI ada nisan lebih baru di sisi lain
//   • Entri dihapus di satu sisi → nisan menang bila lebih baru dari pembaruan
//   • Field mengikuti entri induknya (diganti utuh, bukan digabung per-field)
//
// Kenapa field tidak digabung per-field: satu entri adalah unit yang dipahami
// pengguna. Mencampur password lama dari satu perangkat dengan username baru
// dari perangkat lain akan menghasilkan kredensial yang tak pernah ada — lebih
// berbahaya daripada sekadar memakai versi entri terbaru.
//
// Seluruh operasi berjalan dalam SATU transaksi: gagal di tengah = tak ada
// perubahan sama sekali.

import { Db } from './db';
import { LocalBackup } from './localBackup';
import { SyncState } from './syncState';

export interface MergeReport {
  entriesFromRemote: number;   // entri baru/lebih baru yang diambil dari remote
  entriesKeptLocal: number;    // entri lokal yang menang karena lebih baru
  entriesDeleted: number;      // penghapusan remote yang diterapkan di sini
  groupsFromRemote: number;
  conflicts: number;           // entri yang ada di dua sisi dengan isi berbeda
  passkeysFromRemote: number;  // passkey baru/lebih baru dari perangkat lain
  passkeysDeleted: number;
}

const A = 'remote'; // alias skema vault remote

/**
 * Gabungkan vault remote ke vault lokal. WAJIB dipanggil saat vault TERBUKA
 * (butuh kunci aktif untuk ATTACH). Idempoten: menjalankan dua kali dengan
 * remote yang sama tidak mengubah apa pun pada putaran kedua.
 */
export async function mergeRemoteIntoLocal(): Promise<MergeReport> {
  const staged = await LocalBackup.stageRemoteDb();
  const report: MergeReport = {
    entriesFromRemote: 0, entriesKeptLocal: 0, entriesDeleted: 0,
    groupsFromRemote: 0, conflicts: 0, passkeysFromRemote: 0, passkeysDeleted: 0,
  };

  try {
    await Db.attach(staged.path, A);
    // Skema lama (sebelum migrasi v4) tidak punya tabel nisan. Perlakukan
    // ketiadaannya sebagai "tidak ada penghapusan yang tercatat", bukan galat.
    const remoteHasTombstones = await tableExists(`${A}.deleted_entries`);

    await Db.run('BEGIN IMMEDIATE');
    try {
      // ── 1. GRUP: ambil yang baru/lebih baru dari remote ──
      // Grup harus lebih dulu: entri memiliki FOREIGN KEY ke groups.
      // Nisan grup DIHORMATI, sama seperti entri — tanpa itu, grup yang
      // dihapus di sini akan dibangkitkan lagi oleh perangkat lain (T-038).
      const newGroups = await Db.all<{ id: string }>(`
        SELECT r.id FROM ${A}.groups r
        LEFT JOIN main.groups l ON l.id = r.id
        WHERE (l.id IS NULL OR r.updated_at > l.updated_at)
          AND NOT EXISTS (
            SELECT 1 FROM main.deleted_groups d
            WHERE d.id = r.id AND d.deleted_at >= r.updated_at)`);
      for (const g of newGroups) {
        await Db.run(`INSERT OR REPLACE INTO main.groups(id,title,icon,created_at,updated_at)
          SELECT id,title,icon,created_at,updated_at FROM ${A}.groups WHERE id=?`, [g.id]);
      }
      report.groupsFromRemote = newGroups.length;

      // Grup cadangan untuk entri yatim (lihat blok entri di bawah). Diambil
      // setelah grup digabung agar memilih dari kumpulan terbaru.
      const fallback = await Db.all<{ id: string }>(
        'SELECT id FROM main.groups ORDER BY created_at LIMIT 1');
      const fallbackGroupId = fallback[0]?.id ?? null;

      // ── 2. ENTRI: hitung dulu siapa yang menang, lalu terapkan ──
      const incoming = await Db.all<{ id: string; both: number }>(`
        SELECT r.id AS id, CASE WHEN l.id IS NULL THEN 0 ELSE 1 END AS both
        FROM ${A}.entries r
        LEFT JOIN main.entries l ON l.id = r.id
        WHERE (l.id IS NULL OR r.updated_at > l.updated_at)
          -- jangan bangkitkan entri yang SUDAH dihapus di sini setelah versi remote itu
          AND NOT EXISTS (
            SELECT 1 FROM main.deleted_entries d
            WHERE d.id = r.id AND d.deleted_at >= r.updated_at)`);

      for (const e of incoming) {
        // Field diganti utuh agar tidak tersisa field lama yang sudah dibuang.
        await Db.run('DELETE FROM main.fields WHERE entry_id=?', [e.id]);
        await Db.run('DELETE FROM main.entries WHERE id=?', [e.id]);
        await Db.run(`INSERT INTO main.entries(id,group_id,title,domain,package_name,notes,favorite,created_at,updated_at)
          SELECT id,
                 -- Entri YATIM: grupnya sudah dihapus di sini (nisan menang),
                 -- sehingga FK akan gagal dan MEMBATALKAN SELURUH MERGE. Alihkan
                 -- ke grup cadangan: kehilangan penempatan grup jauh lebih ringan
                 -- daripada kehilangan kredensialnya (T-038).
                 CASE WHEN EXISTS (SELECT 1 FROM main.groups g WHERE g.id = ${A}.entries.group_id)
                      THEN group_id ELSE ? END,
                 title,domain,package_name,notes,favorite,created_at,updated_at
          FROM ${A}.entries WHERE id=?`, [fallbackGroupId, e.id]);
        await Db.run(`INSERT INTO main.fields(id,entry_id,label,value,secret,position,kind)
          SELECT id,entry_id,label,value,secret,position,kind FROM ${A}.fields WHERE entry_id=?`, [e.id]);
        if (e.both) report.conflicts++;
      }
      report.entriesFromRemote = incoming.length;

      // Entri lokal yang lebih baru dari remote: dibiarkan (akan terdorong saat push).
      const kept = await Db.all<{ n: number }>(`
        SELECT COUNT(*) AS n FROM main.entries l
        JOIN ${A}.entries r ON r.id = l.id
        WHERE l.updated_at > r.updated_at`);
      report.entriesKeptLocal = Number(kept[0]?.n ?? 0);

      // ── 3. NISAN REMOTE: terapkan penghapusan dari perangkat lain ──
      if (remoteHasTombstones) {
        const del = await Db.all<{ id: string }>(`
          SELECT d.id FROM ${A}.deleted_entries d
          JOIN main.entries l ON l.id = d.id
          WHERE d.deleted_at > l.updated_at`);   // hanya bila hapus TERJADI SETELAH edit lokal
        for (const d of del) {
          await Db.run('DELETE FROM main.entries WHERE id=?', [d.id]); // CASCADE → fields
          await Db.run('INSERT OR REPLACE INTO main.deleted_entries(id,deleted_at) SELECT id,deleted_at FROM ' +
            `${A}.deleted_entries WHERE id=?`, [d.id]);
        }
        report.entriesDeleted = del.length;

        // Salin nisan remote yang belum kita punya agar penghapusan tidak
        // "berputar balik" lewat perangkat ketiga.
        await Db.run(`INSERT OR IGNORE INTO main.deleted_entries(id,deleted_at)
          SELECT id,deleted_at FROM ${A}.deleted_entries`);
        if (await tableExists(`${A}.deleted_groups`)) {
          await Db.run(`INSERT OR IGNORE INTO main.deleted_groups(id,deleted_at)
            SELECT id,deleted_at FROM ${A}.deleted_groups`);
        }
      }

      // ── 4. PASSKEY: ikut digabung, jika tidak akan HILANG PERMANEN ──
      //
      // Merge diikuti push: hasil gabungan menjadi kebenaran baru di folder
      // sinkron. Bila passkey tidak ikut, passkey yang dibuat di perangkat lain
      // terhapus dari berkas sinkron dan tak bisa dipulihkan (T-035).
      //
      // Kunci pencocokan adalah credential_id (identitas kredensial menurut
      // WebAuthn), bukan baris id lokal. `sign_count` diambil yang TERTINGGI
      // dari kedua sisi — mundurnya counter membuat relying party mencurigai
      // authenticator kloningan dan bisa memblokir akun.
      if (await tableExists(`${A}.passkeys`)) {
        const remoteHasPkTombstones = await tableExists(`${A}.deleted_passkeys`);

        const incomingPk = await Db.all<{ credential_id: string }>(`
          SELECT r.credential_id FROM ${A}.passkeys r
          LEFT JOIN main.passkeys l ON l.credential_id = r.credential_id
          WHERE (l.credential_id IS NULL OR r.updated_at > l.updated_at)
            AND NOT EXISTS (
              SELECT 1 FROM main.deleted_passkeys d
              WHERE d.id = r.id AND d.deleted_at >= r.updated_at)`);

        for (const p of incomingPk) {
          // Hapus dulu baris lama: UNIQUE(rp_id,user_handle) bisa bentrok
          // dengan baris berbeda yang mewakili akun sama.
          await Db.run(`DELETE FROM main.passkeys WHERE credential_id=?
            OR (rp_id, user_handle) IN (SELECT rp_id, user_handle FROM ${A}.passkeys WHERE credential_id=?)`,
            [p.credential_id, p.credential_id]);
          await Db.run(`INSERT INTO main.passkeys(
              id, credential_id, rp_id, rp_name, user_handle, user_name, user_display_name,
              private_key_pkcs8, public_key_cose, sign_count, entry_id, created_at, updated_at)
            SELECT id, credential_id, rp_id, rp_name, user_handle, user_name, user_display_name,
              private_key_pkcs8, public_key_cose, sign_count, entry_id, created_at, updated_at
            FROM ${A}.passkeys WHERE credential_id=?`, [p.credential_id]);
        }
        report.passkeysFromRemote = incomingPk.length;

        // sign_count tidak boleh mundur — ambil nilai tertinggi kedua sisi.
        await Db.run(`UPDATE main.passkeys SET sign_count = MAX(sign_count, COALESCE(
          (SELECT r.sign_count FROM ${A}.passkeys r WHERE r.credential_id = main.passkeys.credential_id), 0))`);

        if (remoteHasPkTombstones) {
          const delPk = await Db.all<{ id: string }>(`
            SELECT d.id FROM ${A}.deleted_passkeys d
            JOIN main.passkeys l ON l.id = d.id
            WHERE d.deleted_at > l.updated_at`);
          for (const d of delPk) await Db.run('DELETE FROM main.passkeys WHERE id=?', [d.id]);
          report.passkeysDeleted = delPk.length;
          await Db.run(`INSERT OR IGNORE INTO main.deleted_passkeys(id,deleted_at)
            SELECT id,deleted_at FROM ${A}.deleted_passkeys`);
        }
      }

      await Db.run('COMMIT');
    } catch (e) {
      await Db.run('ROLLBACK').catch(() => { /* koneksi mungkin sudah rusak */ });
      throw e;
    }
  } finally {
    // Lepas & bersihkan APA PUN yang terjadi — jangan tinggalkan salinan vault.
    await Db.detach(A).catch(() => { /* mungkin belum sempat ter-attach */ });
    await LocalBackup.clearStagedDb().catch(() => { /* best effort */ });
  }

  // Hasil merge adalah keadaan BARU yang belum ada di folder sinkron.
  await SyncState.touch();
  return report;
}

async function tableExists(qualified: string): Promise<boolean> {
  const [schema, table] = qualified.split('.');
  try {
    const rows = await Db.all<{ n: number }>(
      `SELECT COUNT(*) AS n FROM ${schema}.sqlite_master WHERE type='table' AND name=?`, [table]);
    return Number(rows[0]?.n ?? 0) > 0;
  } catch { return false; }
}
