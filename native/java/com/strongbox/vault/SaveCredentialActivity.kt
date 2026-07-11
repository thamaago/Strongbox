package com.strongbox.vault

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.annotation.RequiresApi
import androidx.fragment.app.FragmentActivity
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.util.UUID

/**
 * SaveCredentialActivity — menyimpan kredensial yang ditangkap autofill onSaveRequest.
 *
 * Menerima (matchKey, username, password), unlock biometrik, lalu menyisipkan entri
 * yang TERIKAT ke sumber (domain/paket) ke dalam vault SQLCipher. Tanpa logging nilai.
 */
@RequiresApi(Build.VERSION_CODES.O)
class SaveCredentialActivity : FragmentActivity() {

    companion object {
        private const val EXTRA_MATCH_KEY = "match_key"
        private const val EXTRA_USERNAME = "username"
        private const val EXTRA_PASSWORD = "password"

        fun intentFor(ctx: Context, matchKey: String, username: String?, password: String?): Intent =
            Intent(ctx, SaveCredentialActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(EXTRA_MATCH_KEY, matchKey)
                putExtra(EXTRA_USERNAME, username)
                putExtra(EXTRA_PASSWORD, password)
            }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val matchKey = intent.getStringExtra(EXTRA_MATCH_KEY) ?: return finish()
        val username = intent.getStringExtra(EXTRA_USERNAME)
        val password = intent.getStringExtra(EXTRA_PASSWORD)
        if (username.isNullOrEmpty() && password.isNullOrEmpty()) return finish()

        val inId = resources.configuration.locales[0].language == "in"
        BiometricVaultOpener.open(this, "Strongbox Vault",
            if (inId) "Simpan kredensial baru" else "Save new credential",
            onReady = { db ->
                try {
                    insertCredential(db, matchKey, username, password)
                } catch (_: Exception) {
                } finally {
                    db.close()
                }
                runOnUiThread { finish() }
            },
            onCancel = { finish() })
    }

    private fun insertCredential(db: SQLiteDatabase, matchKey: String, username: String?, password: String?) {
        val parts = matchKey.split(":", limit = 2)
        val type = parts[0]; val value = parts.getOrNull(1) ?: return
        val now = System.currentTimeMillis()

        // ── Kasus umum: entri utk sumber ini SUDAH ADA → perbarui password
        //    (jangan buat duplikat setiap kali pengguna menyetujui simpan).
        val existingId = db.rawQuery(
            if (type == "app") "SELECT id FROM entries WHERE package_name=? LIMIT 1"
            else "SELECT id FROM entries WHERE domain=? LIMIT 1",
            arrayOf(value),
        ).use { c -> if (c.moveToNext()) c.getString(0) else null }

        if (existingId != null) {
            if (!password.isNullOrEmpty()) {
                val updated = db.compileStatement(
                    "UPDATE fields SET value=? WHERE entry_id=? AND (label='Password' OR secret=1)").apply {
                    bindString(1, password); bindString(2, existingId)
                }.executeUpdateDelete()
                if (updated == 0) {
                    db.execSQL("INSERT INTO fields(id,entry_id,label,value,secret,position) VALUES(?,?,?,?,?,?)",
                        arrayOf(UUID.randomUUID().toString(), existingId, "Password", password, 1, 99))
                }
            }
            if (!username.isNullOrEmpty()) {
                val updated = db.compileStatement(
                    "UPDATE fields SET value=? WHERE entry_id=? AND label='Username'").apply {
                    bindString(1, username); bindString(2, existingId)
                }.executeUpdateDelete()
                if (updated == 0) {
                    db.execSQL("INSERT INTO fields(id,entry_id,label,value,secret,position) VALUES(?,?,?,?,?,?)",
                        arrayOf(UUID.randomUUID().toString(), existingId, "Username", username, 0, 98))
                }
            }
            db.execSQL("UPDATE entries SET updated_at=? WHERE id=?", arrayOf(now, existingId))
            markSyncDirty(now)
            return
        }

        // Grup default (buat bila belum ada).
        val inId = resources.configuration.locales[0].language == "in"
        val groupId = db.rawQuery("SELECT id FROM groups ORDER BY title LIMIT 1", null).use { c ->
            if (c.moveToNext()) c.getString(0) else {
                val gid = UUID.randomUUID().toString()
                db.execSQL("INSERT INTO groups(id,title,icon,created_at,updated_at) VALUES(?,?,?,?,?)",
                    arrayOf(gid, if (inId) "Umum" else "General", null, now, now))
                gid
            }
        }

        val title: String; val domain: String?; val pkg: String?
        if (type == "app") {
            pkg = value; domain = null
            title = appLabel(value) ?: value
        } else {
            domain = value; pkg = null; title = value
        }

        val entryId = UUID.randomUUID().toString()
        db.execSQL(
            "INSERT INTO entries(id,group_id,title,domain,package_name,created_at,updated_at) VALUES(?,?,?,?,?,?,?)",
            arrayOf(entryId, groupId, title, domain, pkg, now, now),
        )
        var pos = 0
        if (!username.isNullOrEmpty()) {
            db.execSQL("INSERT INTO fields(id,entry_id,label,value,secret,position) VALUES(?,?,?,?,?,?)",
                arrayOf(UUID.randomUUID().toString(), entryId, "Username", username, 0, pos++))
        }
        if (!password.isNullOrEmpty()) {
            db.execSQL("INSERT INTO fields(id,entry_id,label,value,secret,position) VALUES(?,?,?,?,?,?)",
                arrayOf(UUID.randomUUID().toString(), entryId, "Password", password, 1, pos))
        }
        markSyncDirty(now)
    }

    /**
     * Kontrak sinkron antar perangkat: SEMUA mutasi vault wajib menandai
     * sync.lastWrite (biasanya via SyncState.touch() di JS). Tulisan dari jalur
     * native autofill ini pun harus menandainya — tanpa ini, kredensial hasil
     * autofill tidak pernah ter-push ke perangkat lain.
     */
    private fun markSyncDirty(now: Long) {
        try {
            getSharedPreferences("CapacitorStorage", Context.MODE_PRIVATE)
                .edit().putString("sync.lastWrite", now.toString()).apply()
        } catch (_: Exception) {}
    }

    private fun appLabel(pkg: String): String? = try {
        val pm = packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) { null }
}
