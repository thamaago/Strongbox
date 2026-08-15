package com.strongbox.vault

import android.app.assist.AssistStructure
import android.os.Build
import android.os.CancellationSignal
import android.service.autofill.*
import android.view.View
import android.view.autofill.AutofillId
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * StrongboxAutofillService — perbaikan utama atas celah autofill v2.0.
 *
 * Celah v2.0: kredensial diambil hanya berdasarkan pola judul field
 * ("email"/"password") TANPA mencocokkan aplikasi/website yang meminta.
 * Aplikasi jahat yang menampilkan form login bisa memanen kredensial.
 *
 * Perbaikan di sini:
 *  1) Identifikasi sumber permintaan: package name (app) ATAU web domain
 *     (webDomain pada ViewNode) yang meminta autofill.
 *  2) Hanya tawarkan kredensial yang TERIKAT ke sumber itu lewat verifikasi
 *     Digital Asset Links (app ↔ domain) / pencocokan domain entri.
 *  3) TIDAK membuka vault diam-diam: dataset memerlukan unlock
 *     (Authentication intent → BiometricPrompt) sebelum nilai diisi.
 *
 * Memerlukan API 26+. Di bawahnya, autofill dinonaktifkan (autofill berbasis
 * Accessibility sengaja TIDAK dipakai karena rawan disalahgunakan).
 */
@RequiresApi(Build.VERSION_CODES.O)
class StrongboxAutofillService : AutofillService() {

    override fun onFillRequest(
        request: FillRequest,
        cancellationSignal: CancellationSignal,
        callback: FillCallback
    ) {
        val context = request.fillContexts.lastOrNull() ?: return callback.onSuccess(null)
        val structure = context.structure

        // (1) Tentukan SUMBER permintaan.
        val requestingPackage = structure.activityComponent?.packageName
        val parsed = parseStructure(structure)
        val webDomain = parsed.webDomain   // non-null bila ini WebView/browser
        AutofillDiagnostics.log(this, "fill",
            "dipanggil pkg=${AutofillDiagnostics.redact(requestingPackage)} " +
            "web=${AutofillDiagnostics.redact(webDomain)} " +
            "userField=${AutofillDiagnostics.present(parsed.usernameId)} " +
            "passField=${AutofillDiagnostics.present(parsed.passwordId)}")

        // (2) Tentukan identitas yang diizinkan untuk sumber ini.
        //     - Jika web: gunakan domain (eTLD+1) sebagai kunci pencocokan.
        //     - Jika app: gunakan package; verifikasi DAL bila entri menautkan domain.
        val matchKey = resolveMatchKey(requestingPackage, webDomain)
            ?: run {
                AutofillDiagnostics.log(this, "fill", "TOLAK: sumber tak bisa diverifikasi (matchKey null)")
                return callback.onSuccess(null) // tak bisa diverifikasi → jangan tawarkan apa pun
            }

        if (parsed.usernameId == null && parsed.passwordId == null) {
            AutofillDiagnostics.log(this, "fill", "TOLAK: tak ada field username/password terdeteksi")
            return callback.onSuccess(null)
        }
        AutofillDiagnostics.log(this, "fill", "matchKey=${matchKey::class.simpleName} → bangun dataset terkunci")

        // (3) Bangun dataset yang DIKUNCI: butuh autentikasi sebelum mengisi.
        //     Kita TIDAK membaca DEK/nilai di sini — hanya menyiapkan UI terkunci.
        val inId = resources.configuration.locales[0].language == "in"
        val presentation = RemoteViews(packageName, android.R.layout.simple_list_item_1).apply {
            setTextViewText(android.R.id.text1,
                if (inId) "Strongbox Vault — buka untuk mengisi" else "Strongbox Vault — unlock to fill")
        }

        val datasetBuilder = Dataset.Builder(presentation)
        parsed.usernameId?.let { datasetBuilder.setValue(it, null, presentation) }
        parsed.passwordId?.let { datasetBuilder.setValue(it, null, presentation) }

        // Authentication: intent ini akan memicu unlock (BiometricPrompt) lalu
        // mengembalikan dataset berisi nilai HANYA untuk matchKey yang cocok.
        val authIntent = UnlockAndFillActivity.intentFor(
            this, serializeMatchKey(matchKey), parsed.usernameId, parsed.passwordId,
        )
        val sender = android.app.PendingIntent.getActivity(
            this, matchKey.hashCode(),
            authIntent,
            pendingFlags()
        ).intentSender
        datasetBuilder.setAuthentication(sender)

        val response = FillResponse.Builder()
            .addDataset(datasetBuilder.build())

        // Tawarkan SIMPAN: minta OS memanggil onSaveRequest setelah form dikirim.
        // PENTING (T-050): tipe data HARUS mencerminkan field yang benar-benar
        // ada. Sebelumnya selalu USERNAME|PASSWORD, sehingga OS hanya memicu save
        // bila KEDUA field ada — form username-saja / login dua-langkah (spt
        // Instagram: username dulu, password di layar berikutnya) tak pernah
        // menawarkan simpan. Kini tipe diturunkan dari field yang terdeteksi.
        val saveIds = listOfNotNull(parsed.usernameId, parsed.passwordId).toTypedArray()
        if (saveIds.isNotEmpty()) {
            var saveType = 0
            if (parsed.usernameId != null) saveType = saveType or SaveInfo.SAVE_DATA_TYPE_USERNAME
            if (parsed.passwordId != null) saveType = saveType or SaveInfo.SAVE_DATA_TYPE_PASSWORD
            val saveBuilder = SaveInfo.Builder(saveType, saveIds)
            // Login dua-layar: username & password berada di layar berbeda, jadi
            // simpan baru relevan setelah view lama tak terlihat.
            if (parsed.usernameId != null && parsed.passwordId == null) {
                saveBuilder.setFlags(SaveInfo.FLAG_SAVE_ON_ALL_VIEWS_INVISIBLE)
            }
            response.setSaveInfo(saveBuilder.build())
        }

        callback.onSuccess(response.build())
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        val ctx = request.fillContexts.lastOrNull() ?: return callback.onSuccess()
        val structure = ctx.structure
        val pkg = structure.activityComponent?.packageName
        var username: String? = null
        var password: String? = null
        var domain: String? = null

        fun visit(node: AssistStructure.ViewNode) {
            node.webDomain?.takeIf { it.isNotBlank() }?.let { domain = it }
            val v = node.autofillValue
            if (v != null && v.isText) {
                val text = v.textValue?.toString()
                val hints = node.autofillHints
                val hay = ((node.hint ?: "") + " " + (node.idEntry ?: "")).lowercase()
                when {
                    hints?.any { it == View.AUTOFILL_HINT_PASSWORD } == true -> password = text
                    hints?.any { it == View.AUTOFILL_HINT_USERNAME || it == View.AUTOFILL_HINT_EMAIL_ADDRESS } == true -> username = text
                    password == null && hay.contains("pass") -> password = text
                    username == null && (hay.contains("user") || hay.contains("email") || hay.contains("login")) -> username = text
                }
            }
            for (i in 0 until node.childCount) visit(node.getChildAt(i))
        }
        for (i in 0 until structure.windowNodeCount) visit(structure.getWindowNodeAt(i).rootViewNode)

        val matchKey = resolveMatchKey(pkg, domain)
        if (matchKey == null || (username == null && password == null)) return callback.onSuccess()

        // Penyimpanan butuh unlock + DB → delegasikan ke activity (biometrik).
        // PENTING: startActivity() langsung dari service DIBLOKIR oleh pembatasan
        // background-activity-launch (API 29+) — dialog simpan tak pernah muncul.
        // Jalur resmi: kembalikan IntentSender lewat callback (API 28+); OS yang
        // meluncurkannya atas nama kita.
        val saveIntent = SaveCredentialActivity.intentFor(this, serializeMatchKey(matchKey), username, password)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            var flags = android.app.PendingIntent.FLAG_CANCEL_CURRENT
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                flags = flags or android.app.PendingIntent.FLAG_IMMUTABLE
            }
            val pi = android.app.PendingIntent.getActivity(this, 7001, saveIntent, flags)
            callback.onSuccess(pi.intentSender)
        } else {
            startActivity(saveIntent)   // pra-API 28: BAL belum dibatasi
            callback.onSuccess()
        }
    }

    // ─────────────────── Pencocokan sumber (anti-phishing) ───────────────────

    /**
     * Mengembalikan kunci pencocokan kanonik bila sumber dapat diverifikasi,
     * atau null bila TIDAK boleh ditawari kredensial.
     *
     * Aturan:
     *  - Web domain → normalisasi ke eTLD+1 (mis. "login.bank.co.id" → "bank.co.id").
     *  - App package → cocokkan ke domain via Digital Asset Links bila entri
     *    menyimpan asosiasi; jika tidak ada asosiasi tepercaya, jatuh ke
     *    pencocokan package eksak (entri yang dibuat untuk app itu).
     */
    private fun resolveMatchKey(pkg: String?, webDomain: String?): MatchKey? {
        if (!webDomain.isNullOrBlank()) {
            val etld1 = canonicalDomain(webDomain) ?: return null
            // Jika permintaan datang dari browser yang menampilkan domain web,
            // verifikasi bahwa package browser tepercaya (opsional allowlist).
            return MatchKey.Web(etld1)
        }
        if (!pkg.isNullOrBlank()) {
            // Untuk aplikasi: kembalikan App(pkg) (pencocokan eksak yang aman).
            // Asosiasi app→web yang lebih luas diverifikasi via Digital Asset Links
            // di UnlockAndFillActivity (saat data vault tersedia), agar hanya domain
            // yang benar-benar dimiliki paket ini yang ikut ditawarkan.
            return MatchKey.App(pkg)
        }
        return null
    }

    private fun canonicalDomain(host: String): String? {
        // eTLD+1 akurat via daftar Public Suffix bawaan okhttp (menangani
        // .co.id, .com.br, dst). Mengembalikan null untuk IP/suffix publik → fail-closed.
        val h = host.lowercase().trim().removePrefix("www.")
        return "https://$h".toHttpUrlOrNull()?.topPrivateDomain()
    }

    // ─────────────────── Parsing struktur ───────────────────

    private data class Parsed(
        val usernameId: AutofillId?,
        val passwordId: AutofillId?,
        val webDomain: String?
    )

    private fun parseStructure(structure: AssistStructure): Parsed {
        var username: AutofillId? = null
        var password: AutofillId? = null
        var domain: String? = null

        fun visit(node: AssistStructure.ViewNode) {
            node.webDomain?.takeIf { it.isNotBlank() }?.let { domain = it }
            val id = node.autofillId
            if (id != null) {
                val hints = node.autofillHints
                // Kumpulkan SEMUA sinyal Android, bukan hanya hint. inputType &
                // htmlInfo hampir selalu diset oleh aplikasi/web nyata meski hint
                // resmi tidak ada — inilah yang sebelumnya terlewat (T-053).
                val it0 = node.inputType
                val cls = it0 and android.text.InputType.TYPE_MASK_CLASS
                val varn = it0 and android.text.InputType.TYPE_MASK_VARIATION
                val isTextField = node.autofillType == View.AUTOFILL_TYPE_TEXT
                val isPasswordType =
                    (cls == android.text.InputType.TYPE_CLASS_TEXT &&
                        (varn == android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                         varn == android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                         varn == android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD))
                val isEmailType =
                    varn == android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                    varn == android.text.InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS

                // htmlInfo utk WebView: type/name/autocomplete.
                val html = node.htmlInfo
                val htmlAttrs = html?.attributes?.joinToString(" ") { "${it.first}=${it.second}" }?.lowercase() ?: ""
                val htmlIsPassword = html?.tag == "input" && htmlAttrs.contains("type=password")
                val htmlIsUserish = htmlAttrs.contains("autocomplete=username") ||
                    htmlAttrs.contains("autocomplete=email") ||
                    htmlAttrs.contains("type=email") ||
                    (html?.tag == "input" && (htmlAttrs.contains("name=user") ||
                        htmlAttrs.contains("name=email") || htmlAttrs.contains("name=login")))

                val raw = listOfNotNull(node.hint, node.idEntry, node.contentDescription?.toString())
                    .joinToString(" ").lowercase()

                // Keputusan didelegasikan ke FieldClassifier (logika murni & teruji).
                val role = FieldClassifier.classify(FieldClassifier.Signals(
                    isTextField = isTextField,
                    hasUsernameHint = hints?.any {
                        it == View.AUTOFILL_HINT_USERNAME || it == View.AUTOFILL_HINT_EMAIL_ADDRESS
                    } == true,
                    hasPasswordHint = hints?.any { it == View.AUTOFILL_HINT_PASSWORD } == true,
                    isPasswordInputType = isPasswordType,
                    isEmailInputType = isEmailType,
                    htmlIsPassword = htmlIsPassword,
                    htmlIsUserish = htmlIsUserish,
                    text = raw,
                ))
                when (role) {
                    FieldClassifier.Role.PASSWORD -> password = password ?: id
                    FieldClassifier.Role.USERNAME -> username = username ?: id
                    FieldClassifier.Role.NONE -> {}
                }
            }
            for (i in 0 until node.childCount) visit(node.getChildAt(i))
        }
        for (i in 0 until structure.windowNodeCount) {
            visit(structure.getWindowNodeAt(i).rootViewNode)
        }
        // Heuristik penyelamat: form login dua-langkah sering hanya menampilkan
        // SATU field teks (username dulu). Jika kita menemukan password tapi tak
        // menemukan username, atau sebaliknya, itu tetap sah — build sudah pakai
        // listOfNotNull. Tak ada aksi tambahan di sini; cukup catat hasilnya.
        AutofillDiagnostics.log(
            this@StrongboxAutofillService, "parse",
            "user=${AutofillDiagnostics.present(username)} pass=${AutofillDiagnostics.present(password)} " +
            "web=${AutofillDiagnostics.present(domain)}",
        )
        return Parsed(username, password, domain)
    }

    private fun pendingFlags(): Int {
        var f = android.app.PendingIntent.FLAG_CANCEL_CURRENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            f = f or android.app.PendingIntent.FLAG_MUTABLE
        }
        return f
    }

    sealed class MatchKey {
        data class Web(val etld1: String) : MatchKey()
        data class App(val pkg: String) : MatchKey()
    }

    companion object {
        /** Format stabil yg dipahami UnlockAndFillActivity: "web:domain" / "app:pkg". */
        fun serializeMatchKey(mk: MatchKey): String = when (mk) {
            is MatchKey.Web -> "web:${mk.etld1}"
            is MatchKey.App -> "app:${mk.pkg}"
        }
    }
}
