package com.strongbox.vault

import android.annotation.SuppressLint
import android.os.Build
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.RequiresApi
import androidx.credentials.exceptions.CreateCredentialUnknownException
import androidx.credentials.exceptions.GetCredentialUnknownException
import androidx.credentials.provider.PendingIntentHandler
import androidx.credentials.provider.ProviderCreateCredentialRequest
import androidx.credentials.provider.ProviderGetCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.GetCredentialResponse
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PublicKeyCredential
import androidx.fragment.app.FragmentActivity
import android.app.Activity
import android.content.Intent
import org.json.JSONObject

/**
 * PasskeyActivity — jembatan sistem → unlock → kripto WebView → hasil (T-034).
 *
 * Dilaunch oleh PendingIntent dari StrongboxCredentialProviderService ketika
 * pengguna memilih Strongbox di dialog passkey sistem. Tugasnya:
 *   1. Ambil permintaan sesungguhnya dari intent (PendingIntentHandler).
 *   2. Jalankan kripto WebAuthn di WebView (src/services/webauthn.ts +
 *      PasskeyRepository) — SATU sumber kebenaran kripto, tidak diduplikasi Kotlin.
 *      UV (biometrik) terjadi SATU KALI di sana lewat passkeyBridge.ensureUnlocked;
 *      tidak ada unlock native terpisah (lihat T-042).
 *   3. Kembalikan responseJson ke sistem lewat PendingIntentHandler.setXxxResponse.
 *
 * ═══════════════════════════════════════════════════════════════════════════
 * ⚠⚠ BELUM DIVERIFIKASI DI PERANGKAT — INI KODE YANG WAJIB DIUJI, BUKAN TERBUKTI.
 * Sandbox pembuatan tidak punya Android SDK / perangkat, jadi:
 *   • Kompilasi terhadap androidx.credentials 1.3.x belum dijalankan.
 *   • Handshake WebView↔JS (memuat konteks app, memanggil bridge, menerima
 *     hasil) belum pernah dieksekusi.
 *   • Alur create & get end-to-end di Android 14+ belum diuji dengan RP nyata.
 * DAFTAR UJI PERANGKAT (WAJIB sebelum dianggap selesai):
 *   [ ] Registrasi passkey di situs uji (mis. webauthn.io) via dialog sistem.
 *   [ ] Login memakai passkey itu; verifikasi signCount naik.
 *   [ ] Batal di tengah unlock → sistem menerima pembatalan yang benar.
 *   [ ] Perangkat OnePlus/Oppo (dukungan passkey pihak-ketiga kadang berbeda).
 * Kontrak JS yang diharapkan ada di sisi WebView: window.strongboxPasskey
 *   .create(requestJson, origin) dan .get(requestJson, origin), masing-masing
 *   mengembalikan Promise<string> berisi responseJson WebAuthn.
 * ═══════════════════════════════════════════════════════════════════════════
 */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE) // API 34
class PasskeyActivity : FragmentActivity() {

    private var webView: WebView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val action = intent.getStringExtra(StrongboxCredentialProviderService.EXTRA_ACTION)
        when (action) {
            StrongboxCredentialProviderService.ACTION_CREATE -> handleCreate()
            StrongboxCredentialProviderService.ACTION_GET -> handleGet()
            else -> finishWith(Activity.RESULT_CANCELED, null)
        }
    }

    // ── CREATE (registrasi passkey baru) ──────────────────────────────────────
    private fun handleCreate() {
        val request: ProviderCreateCredentialRequest? =
            PendingIntentHandler.retrieveProviderCreateCredentialRequest(intent)
        val publicKeyRequest = request?.callingRequest as? CreatePublicKeyCredentialRequest
        if (publicKeyRequest == null) { failCreate(); return }

        val origin = request.callingAppInfo.origin
            ?: request.callingAppInfo.packageName // fallback: paket pemanggil

        // UV (biometrik) dilakukan SATU KALI saja, di dalam WebView oleh
        // passkeyBridge (`ensureUnlocked`) — yang memang menghasilkan DEK untuk
        // membaca kunci privat. Unlock native DIHAPUS (T-042): handle DB-nya
        // langsung ditutup dan tak pernah dipakai untuk kripto, jadi ia hanya
        // menambah prompt kedua tanpa nilai keamanan. Tak ada rahasia yang bisa
        // diakses sebelum UV: memuat bundel app tidak mendekripsi apa pun.
        // Sudah berada di main thread (dipanggil dari onCreate).
        runWebAuthn("create", publicKeyRequest.requestJson, origin) { responseJson ->
            if (responseJson == null) { failCreate(); return@runWebAuthn }
            val result = Intent()
            PendingIntentHandler.setCreateCredentialResponse(
                result, CreatePublicKeyCredentialResponse(responseJson))
            finishWith(Activity.RESULT_OK, result)
        }
    }

    // ── GET (assertion / login) ───────────────────────────────────────────────
    private fun handleGet() {
        val request: ProviderGetCredentialRequest? =
            PendingIntentHandler.retrieveProviderGetCredentialRequest(intent)
        val option = request?.credentialOptions
            ?.firstOrNull { it is GetPublicKeyCredentialOption } as? GetPublicKeyCredentialOption
        if (option == null) { failGet(); return }

        val origin = request.callingAppInfo.origin
            ?: request.callingAppInfo.packageName

        // UV satu kali di WebView (lihat catatan di handleCreate, T-042).
        runWebAuthn("get", option.requestJson, origin) { responseJson ->
            if (responseJson == null) { failGet(); return@runWebAuthn }
            val cred = PublicKeyCredential(responseJson)
            val result = Intent()
            PendingIntentHandler.setGetCredentialResponse(
                result, GetCredentialResponse(cred))
            finishWith(Activity.RESULT_OK, result)
        }
    }

    /**
     * Menjalankan kripto WebAuthn di WebView yang memuat konteks app (agar
     * webauthn.ts + PasskeyRepository tersedia dengan DEK yang sudah dibuka di JS).
     *
     * ⚠ BAGIAN INI ADALAH TITIK VERIFIKASI PERANGKAT UTAMA. Detail memuat app,
     * menunggu vault siap, dan bentuk persis bridge JS harus diuji langsung.
     */
    @SuppressLint("SetJavaScriptEnabled")
    private fun runWebAuthn(op: String, requestJson: String, origin: String, done: (String?) -> Unit) {
        val wv = WebView(this)
        webView = wv
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true

        var settled = false
        val finishOnce = { json: String? -> if (!settled) { settled = true; done(json) } }

        wv.addJavascriptInterface(object {
            @JavascriptInterface
            fun onResult(responseJson: String) { runOnUiThread { finishOnce(responseJson) } }
            @JavascriptInterface
            fun onError(@Suppress("UNUSED_PARAMETER") message: String) { runOnUiThread { finishOnce(null) } }
        }, "StrongboxNative")

        wv.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                // Kontrak: konteks app mengekspos window.strongboxPasskey.{create,get}.
                val req = JSONObject().put("op", op).put("request", requestJson).put("origin", origin)
                val js = """
                    (async () => {
                      try {
                        const p = $req;
                        const api = window.strongboxPasskey;
                        if (!api) throw new Error('bridge_absent');
                        const out = p.op === 'create'
                          ? await api.create(p.request, p.origin)
                          : await api.get(p.request, p.origin);
                        StrongboxNative.onResult(out);
                      } catch (e) { StrongboxNative.onError(String(e && e.message || e)); }
                    })();
                """.trimIndent()
                view.evaluateJavascript(js, null)
            }
        }
        // Capacitor menyajikan app di skema ini; rute ?passkey memberi tahu app
        // untuk boot ke mode headless-passkey (tanpa UI penuh).
        wv.loadUrl("https://localhost/index.html?passkey=$op")
    }

    private fun failCreate() {
        val result = Intent()
        PendingIntentHandler.setCreateCredentialException(
            result, CreateCredentialUnknownException())
        finishWith(Activity.RESULT_OK, result) // sistem membaca exception dari intent
    }

    private fun failGet() {
        val result = Intent()
        PendingIntentHandler.setGetCredentialException(
            result, GetCredentialUnknownException())
        finishWith(Activity.RESULT_OK, result)
    }

    private fun finishWith(code: Int, data: Intent?) {
        webView?.destroy(); webView = null
        if (data != null) setResult(code, data) else setResult(code)
        finish()
    }
}
