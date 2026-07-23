package com.strongbox.vault

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.CancellationSignal
import androidx.credentials.provider.CredentialProviderService
import androidx.annotation.RequiresApi
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.provider.BeginCreateCredentialRequest
import androidx.credentials.provider.BeginCreateCredentialResponse
import androidx.credentials.provider.BeginCreatePublicKeyCredentialRequest
import androidx.credentials.provider.BeginGetCredentialRequest
import androidx.credentials.provider.BeginGetCredentialResponse
import androidx.credentials.provider.BeginGetPublicKeyCredentialOption
import androidx.credentials.provider.CreateEntry
import androidx.credentials.provider.ProviderClearCredentialStateRequest
import androidx.credentials.provider.PublicKeyCredentialEntry
import android.os.OutcomeReceiver

/**
 * StrongboxCredentialProviderService — membuat Strongbox Vault muncul di dialog
 * passkey sistem, sejajar dengan Google Password Manager.
 *
 * PEMBAGIAN TUGAS YANG DISENGAJA:
 *  • Kelas ini HANYA menangani protokol Android: menerima permintaan, membaca
 *    daftar passkey yang tersedia, dan menyodorkan PendingIntent.
 *  • SELURUH kripto (pembuatan kunci P-256, authenticatorData, attestation,
 *    tanda tangan) ada di `src/services/webauthn.ts` dan berjalan di WebView
 *    setelah vault dibuka. Alasannya: kunci privat passkey hanya boleh lahir
 *    dan dipakai di balik DEK — bila kripto ditulis ganda di Kotlin, akan ada
 *    dua sumber kebenaran yang bisa menyimpang diam-diam.
 *
 * ALUR: sistem memanggil begin* → kita balas daftar entri + PendingIntent →
 * pengguna memilih → PasskeyActivity terbuka → unlock (biometrik) →
 * WebView menandatangani → hasil dikembalikan ke aplikasi pemanggil.
 *
 * ⚠ BELUM DIVERIFIKASI DI PERANGKAT. Struktur mengikuti API androidx.credentials
 * 1.3.0; pengujian nyata membutuhkan Android 14+ dengan app terpasang dan
 * diaktifkan di Setelan → Sandi, kunci sandi & autofill.
 */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE) // API 34
class StrongboxCredentialProviderService : CredentialProviderService() {

    companion object {
        /** Dibaca PasskeyActivity untuk tahu permintaan mana yang sedang dilayani. */
        const val EXTRA_ACTION = "strongbox.passkey.action"
        const val EXTRA_RP_ID = "strongbox.passkey.rpId"
        const val EXTRA_CREDENTIAL_ID = "strongbox.passkey.credentialId"
        const val ACTION_CREATE = "create"
        const val ACTION_GET = "get"
        private const val REQ_CREATE = 3001
        private const val REQ_GET = 3002
    }

    private fun pendingIntent(action: String, requestCode: Int, extras: Map<String, String>): PendingIntent {
        val intent = Intent(this, PasskeyActivity::class.java).apply {
            putExtra(EXTRA_ACTION, action)
            for ((k, v) in extras) putExtra(k, v)
        }
        return PendingIntent.getActivity(
            this, requestCode, intent,
            // MUTABLE wajib: sistem menyisipkan hasil permintaan ke dalam intent
            // sebelum activity dijalankan. Ini pola resmi Credential Manager.
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    override fun onBeginCreateCredentialRequest(
        request: BeginCreateCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginCreateCredentialResponse, CreateCredentialException>,
    ) {
        if (request !is BeginCreatePublicKeyCredentialRequest) {
            // Sandi biasa ditangani Autofill Service, bukan di sini.
            callback.onResult(BeginCreateCredentialResponse())
            return
        }
        try {
            val entries = listOf(
                CreateEntry(
                    accountName = getString(R.string.app_name),
                    pendingIntent = pendingIntent(ACTION_CREATE, REQ_CREATE, emptyMap()),
                ),
            )
            callback.onResult(BeginCreateCredentialResponse(createEntries = entries))
        } catch (e: Exception) {
            callback.onResult(BeginCreateCredentialResponse())
        }
    }

    override fun onBeginGetCredentialRequest(
        request: BeginGetCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginGetCredentialResponse, GetCredentialException>,
    ) {
        try {
            val entries = mutableListOf<PublicKeyCredentialEntry>()
            for (option in request.beginGetCredentialOptions) {
                if (option !is BeginGetPublicKeyCredentialOption) continue
                // Daftar passkey dibaca dari vault TERENKRIPSI, yang hanya bisa
                // dibuka setelah unlock. Karena service ini berjalan tanpa DEK,
                // kita menyodorkan entri "buka Strongbox" — pemilihan akun yang
                // sesungguhnya terjadi di dalam app setelah terbuka.
                entries += PublicKeyCredentialEntry(
                    context = this,
                    username = getString(R.string.app_name),
                    pendingIntent = pendingIntent(ACTION_GET, REQ_GET, emptyMap()),
                    beginGetPublicKeyCredentialOption = option,
                )
            }
            callback.onResult(BeginGetCredentialResponse(credentialEntries = entries))
        } catch (e: Exception) {
            callback.onResult(BeginGetCredentialResponse())
        }
    }

    override fun onClearCredentialStateRequest(
        request: ProviderClearCredentialStateRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<Void?, ClearCredentialException>,
    ) {
        // Tidak ada state sesi yang perlu dibersihkan: passkey tersimpan
        // permanen di vault dan hanya dibuka lewat unlock eksplisit.
        callback.onResult(null)
    }
}
