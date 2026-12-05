# Analisis proyek Screen Translator

## Struktur dan alur

Aplikasi Android native ini memakai Kotlin, Android Views/Material, coroutine, ML Kit, dan Retrofit/OkHttp. Konfigurasi saat peninjauan: AGP 8.2.1, Kotlin 1.9.22, Gradle 8.7, minimum API 24, target/compile API 34, dan JVM target 17.

`MainActivity` meminta permission dan memulai `ScreenCaptureService`. Service mengambil frame melalui MediaProjection/ImageReader. `TranslationEngine` menjalankan OCR, identifikasi bahasa, penggabungan blok, dan terjemahan offline atau online. `OverlayManager` menampilkan hasil. Event accessibility membersihkan hasil lama dan menjadwalkan capture setelah jeda tidak aktif.

Pemisahan tanggung jawab sudah tersedia. Pekerjaan berat menggunakan dispatcher background, broadcast internal dibatasi ke package aplikasi, dan model/klien umumnya dibuat secara lazy. Katalog bahasa dinamis memiliki fallback Inggris dan disalin dari direktori `i18n/` melalui task build.

## Bug yang diperbaiki

| Temuan | Dampak sebelumnya | Perbaikan |
| --- | --- | --- |
| Semua overlay memakai `TYPE_APPLICATION_OVERLAY`, padahal API ini mulai Android 8 | Pada Android 7/API 24–25, penambahan overlay ditolak dan kegagalannya tertelan `runCatching` | Gunakan helper bersama dengan fallback `TYPE_PHONE` pada API 24–25, termasuk floating control dan loading bubble |
| Locale Indonesia modern menggunakan `id`, sedangkan direktori katalog bernama `in` | Perangkat berbahasa Indonesia dapat menampilkan fallback Inggris | Normalisasi kode `id`/`in`, termasuk locale dengan region, ke katalog `in` |
| `CLEAR_OVERLAY` hanya membatalkan pipeline, bukan konversi frame yang sedang berjalan | Capture lama dapat memulai pipeline baru setelah event scroll/pembersihan | Batalkan capture saat clear/pause dan lakukan penyerahan bitmap di main thread dengan pemeriksaan pembatalan |
| `acquireLatestImage()` berada di luar blok penanganan error | Pelepasan ImageReader bersamaan dengan capture dapat menghasilkan exception yang tidak tertangani di coroutine | Masukkan acquisition ke blok `try`, tutup Image di `finally`, dan recycle bitmap jika belum diserahkan ke engine |
| `onInterrupt()` menonaktifkan flag kesiapan secara permanen | Event berikutnya diabaikan meskipun accessibility service masih terhubung | Hanya batalkan timer pada interrupt; penonaktifan kesiapan tetap dilakukan saat destroy |
| Handler memproses `TYPE_WINDOW_CONTENT_CHANGED`, tetapi XML tidak mendaftarkannya | Perubahan konten tanpa scroll/pergantian window tidak menjadwalkan terjemahan baru | Daftarkan event perubahan konten di konfigurasi accessibility |

## Pengujian dan batas peninjauan

Regression test di `CompatibilityTest` memeriksa batas versi overlay (API 24, 25, 26, 34), alias locale Indonesia, serta normalisasi locale lain. Pemeriksaan statis XML memeriksa parsing resource, pendaftaran event perubahan konten, dan duplikasi key katalog. `git diff --check` digunakan untuk memeriksa whitespace patch.

Hasil verifikasi:

- Empat regression test lulus (`OK (4 tests)`) melalui JUnit 4.13.2 langsung, dikompilasi dengan `kotlinc` lokal 2.4.21 dan classpath Android SDK 34. Ini memverifikasi helper yang diubah, tetapi tidak menggantikan kompilasi aplikasi dengan Kotlin 1.9.22 milik proyek.
- Parsing seluruh XML di `app/src/main/` dan `i18n/`, pemeriksaan duplikasi key katalog, serta `git diff --check` lulus.
- Percobaan Gradle dengan JDK 17 untuk `testDebugUnitTest assembleDebug lintRelease spotlessCheck` tertahan pada resolusi dependensi. Pemeriksaan Maven Central mengembalikan HTTP 429; proses online dihentikan setelah tidak maju. Percobaan ulang `--offline` gagal pada konfigurasi classpath karena dependensi seperti `kotlin-reflect:1.9.22` dan `kotlin-gradle-plugin:1.9.22` belum tersedia di cache. Build aplikasi, unit test melalui Gradle, lint, dan Spotless belum terverifikasi.
- Pengujian MediaProjection, lifecycle accessibility, dan rendering pada perangkat/emulator belum dijalankan; pembacaan kode dan unit test helper tidak membuktikan seluruh alur perangkat berfungsi.

## Skenario uji perangkat

1. Pada API 24/25, berikan permission dan pastikan floating control, loading bubble, serta hasil terjemahan muncul. Ulangi pada API 26+.
2. Pada locale Indonesia (`id-ID`), buka UI utama dan Settings; pastikan teks katalog Indonesia muncul. Uji fallback Inggris pada locale yang tidak tersedia.
3. Scroll berulang saat konversi/OCR berlangsung lalu berhenti. Pastikan capture yang dibatalkan tidak memulai pekerjaan baru dan hasil mengikuti layar terbaru.
4. Pause dari floating control saat capture berlangsung; pastikan overlay dibersihkan. Resume dan picu event layar berikutnya.
5. Picu interrupt accessibility, lalu event scroll/perubahan konten berikutnya; pastikan timer dapat dijadwalkan lagi tanpa reconnect.
6. Pada Android 14, mulai capture dengan persetujuan baru, hentikan melalui notifikasi/dialog sistem, kemudian mulai ulang untuk memeriksa pelepasan resource.

## Prioritas pengembangan berikutnya

- Tambahkan pengujian integrasi lifecycle dan pembatalan pipeline, khususnya interaksi callback ML Kit dengan umur bitmap dan pekerjaan yang saling menggantikan.
- Pisahkan status modul OCR dari model terjemahan: status yang dibaca model manager saat ini berasal dari `TranslateRemoteModel`, sementara OCR disediakan modul Google Play Services. Ini perlu ditinjau bersama perilaku Auto Detect dan onboarding model.
- Perluas pengujian provider untuk kegagalan jaringan, pembatalan request, dan response batch yang tidak sesuai jumlah/tipe input.
- Tinjau quality gate CI: workflow build saat ini menjalankan formatter otomatis dan mengizinkan kegagalan Spotless, sehingga status CI belum menjamin format kode lolos.

Peninjauan ini berfokus pada source, konfigurasi Android, build, dan alur utama; bukan jaminan seluruh kemungkinan bug telah ditemukan.
