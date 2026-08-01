package com.strongbox.vault

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.autofill.Dataset
import android.service.autofill.FillResponse
import android.view.autofill.AutofillId
import android.view.autofill.AutofillManager
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import androidx.fragment.app.FragmentActivity
import net.zetetic.database.sqlcipher.SQLiteDatabase
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * UnlockAndFillActivity — dipanggil saat pengguna memilih dataset autofill terkunci.
 * Unlock biometrik (lewat BiometricVaultOpener) → ambil kredensial untuk matchKey
 * (anti-phishing + Digital Asset Links untuk app↔web) → kembalikan dataset.
 */
@RequiresApi(Build.VERSION_CODES.O)
class UnlockAndFillActivity : FragmentActivity() {

    companion object {
        private const val EXTRA_MATCH_KEY = "match_key"
        private const val EXTRA_USERNAME_ID = "username_id"
        private const val EXTRA_PASSWORD_ID = "password_id"

        fun intentFor(ctx: Context, matchKey: String, usernameId: AutofillId?, passwordId: AutofillId?): Intent =
            Intent(ctx, UnlockAndFillActivity::class.java).apply {
                putExtra(EXTRA_MATCH_KEY, matchKey)
                putExtra(EXTRA_USERNAME_ID, usernameId)
                putExtra(EXTRA_PASSWORD_ID, passwordId)
            }
    }

    private lateinit var matchKey: String
    private var usernameId: AutofillId? = null
    private var passwordId: AutofillId? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        matchKey = intent.getStringExtra(EXTRA_MATCH_KEY) ?: return cancel()
        usernameId = intent.getParcelableExtra(EXTRA_USERNAME_ID)
        passwordId = intent.getParcelableExtra(EXTRA_PASSWORD_ID)

        val inId = resources.configuration.locales[0].language == "in"
        BiometricVaultOpener.open(this, "Strongbox Vault",
            if (inId) "Isi otomatis kredensial" else "Autofill credentials",
            onReady = { db ->
                val response = try { buildResponse(db) } finally { db.close() }
                runOnUiThread { finishWith(response) }
            },
            onCancel = { cancel() })
    }

    private data class Cred(val title: String, val username: String?, val password: String?)

    private fun buildResponse(db: SQLiteDatabase): FillResponse? {
        val creds = queryCredentials(db)
        if (creds.isEmpty()) return null
        val builder = FillResponse.Builder()
        var added = 0
        for (cred in creds) {
            if (cred.username == null && cred.password == null) continue
            val presentation = RemoteViews(packageName, android.R.layout.simple_list_item_2).apply {
                setTextViewText(android.R.id.text1, cred.title)
                setTextViewText(android.R.id.text2, cred.username ?: "")
            }
            val ds = Dataset.Builder(presentation)
            usernameId?.let { id -> cred.username?.let { ds.setValue(id, AutofillValue.forText(it)) } }
            passwordId?.let { id -> cred.password?.let { ds.setValue(id, AutofillValue.forText(it)) } }
            builder.addDataset(ds.build()); added++
        }
        return if (added > 0) builder.build() else null
    }

    /** Ambil kredensial yang TERIKAT ke matchKey (anti-phishing). Tanpa logging. */
    private fun queryCredentials(db: SQLiteDatabase): List<Cred> {
        val parts = matchKey.split(":", limit = 2)
        val type = parts[0]; val value = parts.getOrNull(1) ?: return emptyList()
        val out = ArrayList<Cred>()
        val seen = HashSet<String>()

        val primary = when (type) {
            "app" -> db.rawQuery("SELECT id,title FROM entries WHERE package_name=?", arrayOf(value))
            else -> db.rawQuery("SELECT id,title FROM entries WHERE domain=? OR domain LIKE ?",
                arrayOf(value, "%.$value"))
        }
        primary.use { ec ->
            while (ec.moveToNext()) {
                val id = ec.getString(0)
                if (seen.add(id)) out.add(readCred(db, id, ec.getString(1)))
            }
        }
        AutofillDiagnostics.log(this, "match",
            "type=$type val=${AutofillDiagnostics.redact(value)} cocokLangsung=${out.size}")

        // Aplikasi → web: tambahkan kredensial web hanya untuk domain yang
        // TERVERIFIKASI berasosiasi dgn paket via Digital Asset Links.
        if (type == "app") {
            val byDomain = HashMap<String, MutableList<Pair<String, String>>>()
            db.rawQuery("SELECT id,title,domain FROM entries WHERE domain IS NOT NULL AND domain<>''", null)
                .use { c ->
                    while (c.moveToNext()) {
                        val reg = registrableDomain(c.getString(2)) ?: continue
                        byDomain.getOrPut(reg) { mutableListOf() }.add(c.getString(0) to c.getString(1))
                    }
                }
            if (byDomain.isNotEmpty()) {
                val ok = DigitalAssetLinksVerifier.filterAssociated(this, value, byDomain.keys)
                AutofillDiagnostics.log(this, "match",
                    "DAL: ${byDomain.size} domain diperiksa, ${ok.size} terverifikasi utk paket ini")
                for (d in ok) byDomain[d]?.forEach { (id, title) ->
                    if (seen.add(id)) out.add(readCred(db, id, title))
                }
            }
        }
        AutofillDiagnostics.log(this, "match", "TOTAL kandidat dikembalikan=${out.size}")
        return out
    }

    private fun readCred(db: SQLiteDatabase, id: String, title: String): Cred {
        var username: String? = null; var password: String? = null
        // Kolom `kind` ditambahkan migrasi v2 (dijalankan JS saat app dibuka).
        // Autofill bisa berjalan SEBELUM migrasi pasca-update, jadi deteksi dulu.
        val hasKind = db.rawQuery("PRAGMA table_info(fields)", null).use { c ->
            var f = false
            while (c.moveToNext()) if (c.getString(1) == "kind") { f = true; break }
            f
        }
        val sql = if (hasKind)
            "SELECT label,value,secret,kind FROM fields WHERE entry_id=? ORDER BY position"
        else
            "SELECT label,value,secret,'text' AS kind FROM fields WHERE entry_id=? ORDER BY position"
        db.rawQuery(sql, arrayOf(id))
            .use { fc ->
                while (fc.moveToNext()) {
                    val label = fc.getString(0).lowercase()
                    val v = fc.getString(1); val secret = fc.getInt(2) == 1
                    val kind = fc.getString(3) ?: "text"
                    if (kind == "totp") continue  // kode 2FA BUKAN password login
                    if (secret && password == null) password = v
                    else if (!secret && username == null &&
                        (label.contains("user") || label.contains("email") || label.contains("login"))) username = v
                }
            }
        return Cred(title, username, password)
    }

    private fun registrableDomain(host: String): String? =
        "https://${host.lowercase().trim().removePrefix("www.")}".toHttpUrlOrNull()?.topPrivateDomain()

    private fun finishWith(response: FillResponse?) {
        if (response == null) return cancel()
        setResult(RESULT_OK, Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, response))
        finish()
    }

    private fun cancel() { setResult(RESULT_CANCELED); finish() }
}
