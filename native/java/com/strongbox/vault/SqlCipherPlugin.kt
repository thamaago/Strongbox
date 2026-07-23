package com.strongbox.vault

import com.getcapacitor.JSArray
import com.getcapacitor.JSObject
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.CapacitorPlugin
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.io.File

/**
 * SqlCipherPlugin — lapisan database terenkripsi.
 *
 * Kunci DB = DEK acak (hex) dari VaultCryptoPlugin, BUKAN master password.
 * DEK sudah 256-bit penuh, jadi kita pakai raw-key SQLCipher ("x'<hex>'")
 * dan melewati KDF internal SQLCipher (lebih cepat & deterministik).
 *
 * Kontrak keamanan:
 *  - keyHex hanya transit; tidak disimpan di field selain handle DB yang aktif.
 *  - close() menutup koneksi sehingga DEK tak lagi tertahan di SQLCipher.
 *  - Tidak ada logging query/parameter (anti-temuan #3 audit).
 */
@CapacitorPlugin(name = "SqlCipher")
class SqlCipherPlugin : Plugin() {

    private var db: SQLiteDatabase? = null

    override fun load() {
        // sqlcipher-android (penerus android-database-sqlcipher yang dihentikan):
        // wajib utk dukungan 16 KB page size (syarat Play utk target API 35+).
        System.loadLibrary("sqlcipher")
    }

    /** Kunci koneksi aktif; null saat terkunci. Lihat catatan di open(). */
    private var openKeyHex: String? = null

    private fun dbFile(name: String): File =
        context.getDatabasePath(name).also { it.parentFile?.mkdirs() }

    private fun rawKey(hex: String) = "x'$hex'"

    /**
     * Batasi jejak memori DB agar ramah perangkat lawas/low-RAM:
     *  - cache_size kecil (~1.5 MB) alih-alih default per-koneksi.
     *  - mmap_size=0 → tidak memetakan file ke memori (hemat RAM, hindari spike).
     *  - temp_store=FILE → tabel/indeks sementara ke disk, bukan RAM.
     */
    private fun applyLowMemoryPragmas(d: SQLiteDatabase) {
        try {
            d.rawExecSQL("PRAGMA cache_size = -1500;") // KB (negatif = ukuran dlm KB)
            d.rawExecSQL("PRAGMA mmap_size = 0;")
            d.rawExecSQL("PRAGMA temp_store = FILE;")
        } catch (_: Exception) { /* abaikan; default tetap berfungsi */ }
    }

    // ───────────────── open / create ─────────────────

    @PluginMethod
    fun open(call: PluginCall) {
        val name = call.getString("name") ?: return call.reject("name required")
        val keyHex = call.getString("keyHex") ?: return call.reject("keyHex required")
        try {
            db?.close()
            db = SQLiteDatabase.openOrCreateDatabase(dbFile(name), rawKey(keyHex), null, null, null)
            // Kunci disimpan HANYA selama koneksi hidup, semata agar ATTACH
            // (merge sinkron per-entri) tak perlu meminta DEK menyeberang ke JS
            // lagi. Dibuang di close(). Handle DB sendiri sudah memegang kunci
            // secara internal, jadi ini tidak menambah permukaan serangan baru.
            openKeyHex = keyHex
            applyLowMemoryPragmas(db!!)
            db!!.rawQuery("SELECT count(*) FROM sqlite_master", null).use { /* validasi kunci */ }
            call.resolve(JSObject().put("ok", true))
        } catch (e: Exception) {
            db = null
            call.reject("open_failed: ${e.message}")
        }
    }

    @PluginMethod
    fun close(call: PluginCall) {
        try { db?.close() } catch (_: Exception) {}
        db = null
        openKeyHex = null
        call.resolve(JSObject().put("ok", true))
    }

    @PluginMethod
    fun isOpen(call: PluginCall) {
        call.resolve(JSObject().put("open", db?.isOpen == true))
    }

    /** Pastikan file DB konsisten di disk sebelum dibackup (checkpoint WAL). */
    @PluginMethod
    fun flush(call: PluginCall) {
        try {
            db?.rawExecSQL("PRAGMA wal_checkpoint(TRUNCATE);")
            call.resolve(JSObject().put("ok", true))
        } catch (e: Exception) {
            // Mode jurnal non-WAL: tidak masalah, file sudah konsisten.
            call.resolve(JSObject().put("ok", true))
        }
    }

    // ───────────────── rekey (migrasi v2 & ganti DEK) ─────────────────

    /**
     * Membuka app.db lama dengan master password mentah (cara v2.0), lalu
     * mengganti kuncinya ke DEK acak baru. Setelah ini, kunci DB tak lagi
     * berkaitan dengan password.
     */
    @PluginMethod
    fun rekey(call: PluginCall) {
        val name = call.getString("name") ?: "app.db"
        val oldPassword = call.getString("oldPassword")
            ?: return call.reject("oldPassword required")
        val newKeyHex = call.getString("newKeyHex")
            ?: return call.reject("newKeyHex required")
        try {
            // Buka dengan password lama (v2.0 memakai password sebagai passphrase KDF).
            val tmp = SQLiteDatabase.openOrCreateDatabase(dbFile(name), oldPassword, null, null, null)
            tmp.rawExecSQL("PRAGMA rekey = \"${rawKey(newKeyHex)}\";")
            tmp.close()
            call.resolve(JSObject().put("ok", true))
        } catch (e: Exception) {
            call.reject("rekey_failed: ${e.message}")
        }
    }

    // ───────────────── execute / query ─────────────────

    /**
     * Lampirkan berkas vault LAIN (hasil unduhan sinkron) sebagai skema kedua,
     * memakai kunci yang sama dengan koneksi aktif. Dipakai merge per-entri:
     * dengan begitu perbandingan baris dilakukan di dalam SQLite, tanpa
     * mengeluarkan isi vault ke lapisan JS.
     */
    @PluginMethod
    fun attach(call: PluginCall) {
        val path = call.getString("path") ?: return call.reject("path required")
        val alias = call.getString("alias") ?: "remote"
        val d = db ?: return call.reject("db_not_open")
        val key = openKeyHex ?: return call.reject("no_key")
        if (!alias.matches(Regex("^[A-Za-z_][A-Za-z0-9_]*$"))) return call.reject("bad_alias")

        // KERAS: hanya berkas staging milik kita sendiri yang boleh dilampirkan.
        // Tanpa batas ini, siapa pun yang bisa memanggil jembatan (mis. lewat
        // celah di WebView) dapat me-ATTACH berkas sembarang DAN membaca/menulisnya
        // memakai kunci vault — jalur eksfiltrasi yang sangat berbahaya (T-036).
        val allowed = File(File(context.filesDir, "merge"), "remote.db").canonicalPath
        val requested = try { File(path).canonicalPath } catch (_: Exception) { null }
        if (requested != allowed) return call.reject("path_not_allowed")

        try {
            val safePath = requested.replace("'", "''")
            d.rawExecSQL("ATTACH DATABASE '$safePath' AS $alias KEY \"x'$key'\"")
            call.resolve(JSObject().put("ok", true))
        } catch (e: Exception) {
            // JANGAN pernah meneruskan pesan exception mentah: pesan SQLite bisa
            // memuat ULANG pernyataan SQL yang gagal — termasuk kunci vault di
            // dalamnya — sehingga DEK bocor ke lapisan JS/log (T-037).
            call.reject("attach_failed")
        }
    }

    @PluginMethod
    fun detach(call: PluginCall) {
        val alias = call.getString("alias") ?: "remote"
        if (!alias.matches(Regex("^[A-Za-z_][A-Za-z0-9_]*$"))) return call.reject("bad_alias")
        try {
            db?.rawExecSQL("DETACH DATABASE $alias")
            call.resolve(JSObject().put("ok", true))
        } catch (e: Exception) { call.reject("detach_failed") }
    }

    @PluginMethod
    fun execute(call: PluginCall) {
        val d = db ?: return call.reject("db_not_open")
        val sql = call.getString("sql") ?: return call.reject("sql required")
        val params = call.getArray("params", JSArray()) ?: JSArray()
        try {
            d.execSQL(sql, toArgs(params))
            call.resolve(JSObject().put("ok", true))
        } catch (e: Exception) {
            call.reject("execute_failed: ${e.message}")
        }
    }

    @PluginMethod
    fun query(call: PluginCall) {
        val d = db ?: return call.reject("db_not_open")
        val sql = call.getString("sql") ?: return call.reject("sql required")
        val params = call.getArray("params", JSArray()) ?: JSArray()
        try {
            val rows = JSArray()
            d.rawQuery(sql, toStringArgs(params)).use { c ->
                val cols = c.columnNames
                while (c.moveToNext()) {
                    val row = JSObject()
                    for (i in cols.indices) {
                        when (c.getType(i)) {
                            android.database.Cursor.FIELD_TYPE_NULL -> row.put(cols[i], null as Any?)
                            android.database.Cursor.FIELD_TYPE_INTEGER -> row.put(cols[i], c.getLong(i))
                            android.database.Cursor.FIELD_TYPE_FLOAT -> row.put(cols[i], c.getDouble(i))
                            else -> row.put(cols[i], c.getString(i))
                        }
                    }
                    rows.put(row)
                }
            }
            call.resolve(JSObject().put("rows", rows))
        } catch (e: Exception) {
            call.reject("query_failed: ${e.message}")
        }
    }

    private fun toArgs(arr: JSArray): Array<Any?> =
        Array(arr.length()) { i -> arr.opt(i).let { if (it == JSObject.NULL) null else it } }

    private fun toStringArgs(arr: JSArray): Array<String?> =
        Array(arr.length()) { i -> arr.opt(i)?.toString() }
}
