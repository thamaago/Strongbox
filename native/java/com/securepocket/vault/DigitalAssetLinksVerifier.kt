package com.securepocket.vault

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * DigitalAssetLinksVerifier — verifikasi asosiasi app↔domain (RFC: Digital Asset Links).
 *
 * Tujuan keamanan (melengkapi anti-phishing autofill): hanya boleh berbagi
 * kredensial web sebuah domain ke sebuah aplikasi jika domain itu MENYATAKAN
 * (lewat /.well-known/assetlinks.json) bahwa paket + sidik jari sertifikat aplikasi
 * tersebut berwenang. Tanpa ini, aplikasi jahat bisa mengaku sebagai bank.com.
 *
 * Strategi: cache-first dengan TTL; pada cache-miss, ambil sinkron (timeout pendek)
 * karena sudah berjalan di thread latar autofill. FAIL-CLOSED pada error apa pun.
 */
object DigitalAssetLinksVerifier {

    private const val CACHE = "DalCache"
    private const val TTL_MS = 7L * 24 * 60 * 60 * 1000 // 7 hari
    private const val REL_LOGIN = "delegate_permission/common.get_login_creds"
    private const val REL_ALL = "delegate_permission/common.handle_all_urls"

    private val client by lazy {
        OkHttpClient.Builder()
            .callTimeout(3, TimeUnit.SECONDS)
            .connectTimeout(3, TimeUnit.SECONDS)
            .build()
    }

    /** Saring domain yang terasosiasi dengan paket (untuk autofill app→web). */
    fun filterAssociated(ctx: Context, pkg: String, domains: Collection<String>): Set<String> =
        domains.filter { isAssociated(ctx, pkg, it) }.toSet()

    fun isAssociated(ctx: Context, pkg: String, domain: String): Boolean {
        val key = "$pkg|$domain"
        val prefs = ctx.getSharedPreferences(CACHE, Context.MODE_PRIVATE)
        val cached = prefs.getString(key, null)
        if (cached != null) {
            val sep = cached.indexOf(':')
            val ts = cached.substring(0, sep).toLongOrNull() ?: 0
            if (System.currentTimeMillis() - ts < TTL_MS) return cached.substring(sep + 1) == "1"
        }
        val ok = try { verifyOverNetwork(ctx, pkg, domain) } catch (e: Exception) { false }
        prefs.edit().putString(key, "${System.currentTimeMillis()}:${if (ok) "1" else "0"}").apply()
        return ok
    }

    // ─────────────── network ───────────────

    private fun verifyOverNetwork(ctx: Context, pkg: String, domain: String): Boolean {
        val ours = sha256CertFingerprints(ctx, pkg)
        if (ours.isEmpty()) return false
        val req = Request.Builder()
            .url("https://$domain/.well-known/assetlinks.json")
            .header("Accept", "application/json")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return false
            val body = resp.body?.string() ?: return false
            val statements = JSONArray(body)
            for (i in 0 until statements.length()) {
                val st = statements.optJSONObject(i) ?: continue
                val rels = st.optJSONArray("relation") ?: continue
                val hasRel = (0 until rels.length()).any {
                    val r = rels.optString(it); r == REL_LOGIN || r == REL_ALL
                }
                if (!hasRel) continue
                val target = st.optJSONObject("target") ?: continue
                if (target.optString("namespace") != "android_app") continue
                if (target.optString("package_name") != pkg) continue
                val fps = target.optJSONArray("sha256_cert_fingerprints") ?: continue
                for (j in 0 until fps.length()) {
                    if (ours.contains(normalizeFp(fps.optString(j)))) return true
                }
            }
        }
        return false
    }

    // ─────────────── cert fingerprint ───────────────

    /** SHA-256 sertifikat penandatangan paket, format DAL "AA:BB:CC:…". */
    private fun sha256CertFingerprints(ctx: Context, pkg: String): Set<String> {
        val pm = ctx.packageManager
        val sigs: Array<android.content.pm.Signature> = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
                val si = info.signingInfo ?: return emptySet()
                if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
            } else {
                @Suppress("DEPRECATION", "PackageManagerGetSignatures")
                pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES).signatures
            } ?: return emptySet()
        } catch (e: Exception) { return emptySet() }

        val md = MessageDigest.getInstance("SHA-256")
        return sigs.mapNotNull { sig ->
            runCatching {
                md.reset()
                val digest = md.digest(sig.toByteArray())
                digest.joinToString(":") { "%02X".format(it) }
            }.getOrNull()
        }.toSet()
    }

    private fun normalizeFp(s: String): String = s.trim().uppercase()
}
