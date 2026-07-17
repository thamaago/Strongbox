---
slug: cap8-kotlin-2
confidence: 0.9
tags: [ci, native]
---
## Trigger
Build Gradle gagal setelah upgrade mayor Capacitor, atau menambah dependensi
Android modern (2025+) ke proyek ini.
## Action
Selaraskan rantai versi SATU PAKET: Capacitor 8 = Kotlin **2.2.20** + AGP 8.13 +
Gradle wrapper 8.14.3 + SDK 36. KGP 1.9 tidak bisa membaca metadata Kotlin 2.x →
"incompatible version of Kotlin metadata". Di Kotlin 2.2 blok `kotlinOptions{}`
DIHAPUS (error, bukan warning) → pakai `kotlin { compilerOptions { jvmTarget =
org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }`. Patch gradle berbasis teks
wajib diakhiri ASSERTION yang melempar bila hasil akhir tak memuat wiring.
## Action (tambahan dari run kedua)
(1) Ekstensi plugin (`kotlin{}`, `kotlinOptions` dlm android{}) TIDAK andal di
script `apply from:` → konfigurasi via
`tasks.withType(org.jetbrains.kotlin.gradle.tasks.KotlinCompile)` yang selalu ada.
(2) Template Capacitor bisa `apply plugin:` ATAU `plugins{} DSL` — sisipan plugin
wajib mendukung keduanya, dan HARUS diuji simulasi kedua format sebelum push.
Gejala khasnya: getMissingProperty di strongbox.gradle (plugin Kotlin tak pernah
ter-apply karena regex sisipan tak cocok format template).

## Evidence
Build #? gagal 1m28s di "Build debug APK" pasca-migrasi API 36: apply-native
mem-pin Kotlin 1.9.24 dari era Cap 6 + strongbox.gradle memakai kotlinOptions.
Dikonfirmasi dokumen resmi capacitorjs.com/docs/updating/8-0.
