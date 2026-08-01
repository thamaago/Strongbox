package com.strongbox.vault

/**
 * Token internal. DIAG melindungi pengaktifan AutofillDiagnostics lewat adb
 * broadcast agar tak sembarang aplikasi bisa menyalakannya.
 *
 * ⚠ Nilai ini sengaja BUKAN rahasia kriptografis — perannya hanya mencegah
 * pengaktifan tak sengaja/otomatis. Pertahanan sesungguhnya: diagnostik hanya
 * mencatat METADATA (tanpa rahasia), ke penyimpanan privat, dan `run-as` untuk
 * menariknya hanya berfungsi pada build debuggable / oleh pemilik perangkat.
 *
 * CATATAN RILIS: idealnya diagnostik ini dikompilasi-keluar di rilis (mis. lewat
 * BuildConfig.DEBUG bila buildConfig diaktifkan di Gradle). Selama itu belum
 * diatur, keamanannya tetap terjaga oleh tiga lapis di atas — tapi sebaiknya
 * jadikan follow-up sebelum rilis Play Store. Lihat temuan T-051.
 */
object BuildTokens {
    const val DIAG = "sbx-diag-7c1a"
}
