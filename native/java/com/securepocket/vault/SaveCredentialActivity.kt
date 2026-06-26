package com.securepocket.vault

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.annotation.RequiresApi
import androidx.fragment.app.FragmentActivity
import net.sqlcipher.database.SQLiteDatabase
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

        BiometricVaultOpener.open(this, "Pocket", "Simpan kredensial baru",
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

        // Grup default (buat bila belum ada).
        val groupId = db.rawQuery("SELECT id FROM groups ORDER BY title LIMIT 1", null).use { c ->
            if (c.moveToNext()) c.getString(0) else {
                val gid = UUID.randomUUID().toString()
                db.execSQL("INSERT INTO groups(id,title,icon,created_at,updated_at) VALUES(?,?,?,?,?)",
                    arrayOf(gid, "Umum", null, now, now))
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
    }

    private fun appLabel(pkg: String): String? = try {
        val pm = packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) { null }
}
