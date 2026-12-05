# Aturan kerja proyek Screen Translator

## Lingkup dan arsitektur

- Proyek ini adalah aplikasi Android native Kotlin, satu modul `app`, package `com.rocat.translator`.
- Gunakan JDK 17, Gradle Wrapper, dan Android SDK 34. Pertahankan dukungan `minSdk 24`, `targetSdk 34`, dan JVM target 17 kecuali tugas memang meminta perubahan kompatibilitas.
- `MainActivity` menangani konfigurasi, permission, dan model manager; `ScreenCaptureService` memiliki MediaProjection dan lifecycle capture; `InactivityAccessibilityService` memicu capture; `TranslationEngine` mengelola OCR/terjemahan; `OverlayManager` menggambar overlay. Provider jaringan ada di package `online`.

## Aturan perubahan

- Baca implementasi terkait sebelum mengubahnya. Buat perbaikan terfokus dan pertahankan perubahan pengguna yang sudah ada, termasuk file yang belum dilacak Git.
- Ikuti gaya Kotlin yang ada dan konfigurasi Spotless/ktlint di `app/build.gradle.kts`. Hindari pemformatan massal file yang tidak terkait.
- Jalankan OCR, jaringan, dan konversi bitmap di luar main thread. Lakukan operasi View/WindowManager di main thread.
- Propagasikan `CancellationException`; hasil capture lama tidak boleh menggambar overlay setelah layar berubah atau layanan di-pause/dihentikan.
- Kelola lifecycle `Image`, bitmap, recognizer, translator, callback, receiver, dan coroutine. Jangan mendaur ulang bitmap yang masih digunakan pekerjaan lain.
- API Android di atas API 24 wajib diberi pemeriksaan versi dan fallback yang sesuai, terutama overlay, foreground service, notification, dan MediaProjection.
- Pertahankan persetujuan pengguna untuk overlay, accessibility, dan screen recording. Jangan melewati permission sistem.
- Jangan menyimpan API key, token, keystore, atau data capture pengguna dalam source, log, maupun test fixture. Jangan mengubah endpoint provider tanpa kebutuhan tugas.

## Teks dan resource

- Katalog UI dinamis bersumber dari `i18n/en/strings.xml` dan `i18n/in/strings.xml`. Tambahkan key baru pada kedua katalog dan pertahankan kesesuaian placeholder format.
- `app/src/main/assets/i18n/` merupakan salinan yang disinkronkan task `copyI18nAssets` sebelum build; edit sumber `i18n/` terlebih dahulu.
- Resource Android statis ada di `app/src/main/res/`. Pertahankan fallback bahasa Inggris pada `I18nManager` dan dukungan kode Indonesia `id`/`in`.

## Verifikasi

- Jalankan `bash ./gradlew testDebugUnitTest assembleDebug` untuk perubahan perilaku/build dan `bash ./gradlew lintRelease` untuk pemeriksaan Android.
- Jalankan `bash ./gradlew spotlessCheck`. Jika format lama sudah bermasalah, laporkan dan perbaiki hanya bagian yang relevan; jangan menyembunyikan kegagalan pemeriksaan.
- Tambahkan regression test untuk bug yang dapat diuji secara otomatis. Verifikasi lifecycle capture, pause/resume, scroll, permission, dan overlay pada perangkat/emulator bila tersedia, termasuk API 24/25 dan Android 14.
- Jangan mengklaim pengujian perangkat atau build berhasil jika belum dijalankan. Laporkan kendala lingkungan/dependensi secara spesifik.
- Build release memakai R8/resource shrinking dan fallback debug signing. Jangan mengubah versi, signing, atau workflow rilis tanpa kebutuhan tugas.
