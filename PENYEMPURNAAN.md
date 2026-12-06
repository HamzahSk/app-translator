# Penyempurnaan Screen Translator — 5 Desember 2026

## Implementasi

- UI Android Views/Material memakai Matcha pada tema terang dan Midnight Blue pada tema gelap. Permukaan, outline, teks, radius 20dp, dropdown, tombol layanan, floating control, loading bubble, dan default overlay diselaraskan. Warna overlay custom yang sudah tersimpan tetap dihormati. Konten memiliki padding bawah 128dp agar dapat digulir melewati tombol layanan.
- Manajer bahasa dibuka melalui dialog tersendiri, sehingga puluhan bahasa tidak memenuhi halaman utama. Modul OCR ditampilkan terpisah dari seluruh model terjemahan yang didukung ML Kit. Model terjemahan mempunyai pencarian, download, hapus dengan konfirmasi, status loading/gagal, dan refresh. Callback download tetap memperbarui status saat Activity masuk background. Modul OCR bersama dikelola Google Play services; aplikasi memasangnya dan memeriksa ketersediaan, bukan menjanjikan penghapusan modul bersama.
- Default sumber tetap Auto-Detect. OCR tidak lagi bergantung pada flag model terjemahan. Kandidat lima skrip dibandingkan berdasarkan cakupan karakter dan skrip; tag bahasa dinormalisasi, termasuk alias Indonesia, Mandarin regional, Hebrew, dan Filipino. Kode terjemahan diperiksa melalui `TranslateLanguage.fromLanguageTag`. Bahasa `und` tidak diam-diam dianggap Inggris. Model sumber/tujuan yang diperlukan diunduh sebelum terjemahan; tanpa internet dan tanpa model, pengguna menerima pesan kegagalan dan dapat membuka manajer paket. Menghapus model tidak menjamin model tidak akan diunduh lagi ketika dibutuhkan.
- Pengaturan sumber, tujuan, dan mode diambil sekali untuk setiap pipeline. Pekerjaan pengganti membatalkan pipeline lama; render dan loading memeriksa pembatalan di main thread, dan antrean overlay memakai generasi untuk menolak draw yang sudah usang. Setiap OCR memiliki salinan bitmap sendiri yang baru dilepas saat Task ML Kit selesai. Translator digunakan per batch dan ditutup setelah task terakhir selesai, termasuk saat pembatalan/timeout. Timeout menghentikan batch sebelum task terjemahan berikutnya dapat menimpa pemilik resource. Warmup yang mengunduh model tanpa kebutuhan capture dihapus.
- OpenAI-compatible Chat Completions dan Gemini GenerateContent mendukung pilihan provider, saran model dan nama model custom, instruction natural/comic/literal/custom, pemilihan format API, base URL HTTPS, endpoint relatif atau URL dengan origin yang sama, serta temperature di pengaturan lanjutan. Respons batch JSON memakai ID blok dan menolak ID duplikat/hilang, tipe salah, jumlah salah, atau teks kosong; urutan dikembalikan sesuai OCR. Format JSON batch berlaku pada kedua format API, bukan endpoint ketiga.
- API key terenkripsi AES-GCM dengan key Android Keystore; ciphertext berada di `noBackupFilesDir`. Preferensi key lama dimigrasikan saat dibaca. Nama model custom lama dimigrasikan dan model baru disimpan per provider. Key Gemini dikirim melalui header. Redirect dinonaktifkan untuk menjaga header kredensial pada origin yang dikonfigurasi. Teks field key tidak disimpan dalam state View. Pembatalan request dipropagasikan, termasuk request provider legacy; exception jaringan tidak dicetak bersama URL/key.
- Katalog Inggris/Indonesia memiliki 124 key yang sesuai dan asetnya disinkronkan melalui `copyI18nAssets`. Pilihan bahasa aplikasi dipakai oleh `I18nManager` dan layar diperbarui setelah Settings ditutup. Fallback Inggris dan alias `id`/`in` tetap dipertahankan.
- Tidak ada perubahan minSdk 24, target/compile SDK 34, JVM 17, versi aplikasi, signing, ataupun workflow release. Spotless juga merapikan satu helper overlay terkait yang sebelumnya tidak memenuhi format.

## Referensi resmi yang dibaca

- [ML Kit Translation Android — model download, list, delete dan close](https://developers.google.com/ml-kit/language/translation/android)
- [ML Kit Text Recognition v2 Android — skrip dan modul Google Play services](https://developers.google.com/ml-kit/vision/text-recognition/v2/android)
- [Google Play services ModuleInstallClient — availability, install dan status listener](https://developers.google.com/android/guides/module-install-apis)
- [Gemini GenerateContent API](https://ai.google.dev/api/generate-content)

## Verifikasi

Dijalankan menggunakan JDK 17 dan Gradle Wrapper:

| Pemeriksaan | Hasil |
| --- | --- |
| `bash ./gradlew spotlessApply spotlessCheck --no-daemon` | Lulus |
| `bash ./gradlew testDebugUnitTest assembleDebug --no-daemon` | Lulus; 12 test, tanpa kegagalan |
| `bash ./gradlew lintRelease --no-daemon` | Lulus; 0 error, 76 warning |
| Parsing semua XML, kesamaan key/placeholder katalog, kesamaan sumber/aset, `git diff --check` | Lulus |

Unit test meliputi default preferensi dan nilai tersimpan, migrasi/model per provider, normalisasi bahasa, pemetaan skrip OCR, pemilihan cakupan OCR, validasi respons batch dan pemulihan urutan ID, helper overlay API 24/25/26/34, serta alias locale Indonesia. Laporan mesin berada di `app/build/reports/tests/testDebugUnitTest/` dan `app/build/reports/lint-results-release.html`; APK debug berada di `app/build/outputs/apk/debug/`.

## Batas verifikasi

Tidak ada perangkat/emulator terhubung (`adb devices` kosong). Tampilan aktual belum diverifikasi melalui screenshot; review independen dilakukan terhadap kode dan alur, tanpa penilaian visual. Skenario izin MediaProjection, scroll/pause/resume, rotasi, screenshot panjang, dan rendering API 24/25 serta Android 14 tetap perlu diuji di perangkat sesuai `ANALISIS_PROYEK.md`.

Tidak ada request berbayar/berkredensial ke provider dan tidak ada pengujian download model nyata. Auto-Detect membandingkan kelima skrip sehingga dapat lebih lambat daripada sumber eksplisit. Task ML Kit yang sedang berjalan tidak bisa dihentikan oleh coroutine; bitmap/klien yang masih dimilikinya ditahan sampai completion callback untuk mencegah use-after-recycle. OCR lima skrip tidak berarti semua skrip dari seluruh bahasa terjemahan didukung. Warning lint yang tersisa mencakup string fallback XML yang diganti katalog saat runtime, API usang, dan peringatan kompatibilitas helper; tidak disembunyikan atau dijadikan baseline baru.
