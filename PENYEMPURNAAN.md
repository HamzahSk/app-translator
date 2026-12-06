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

## Perbaikan lanjutan — 6 Desember 2026

### Temuan dan perubahan

- **Auto-Detect/tema:** daftar sumber selalu berisi `auto`; tidak ditemukan cabang yang menghapusnya khusus pada Light. Dropdown sebelumnya memakai layout framework tanpa warna item eksplisit dan adapter yang bisa memfilter pilihan. Pemilihan juga memakai indeks daftar asli, bukan item adapter yang sedang ditampilkan. Sumber/tujuan sekarang memakai Material dropdown, adapter katalog tanpa filter, baris dengan pasangan `colorOnSurface`/`colorSurface`, dan pemetaan dari item terpilih. Bahasa aplikasi juga memakai baris bertema. Pergantian tema tetap melalui recreation AppCompat dan perubahan bahasa melalui recreation setelah Settings ditutup. Penyebab visual spesifik Light belum dapat dipastikan tanpa reproduksi perangkat; perubahan ini menutup celah tema/filter yang ditemukan dalam audit.
- **Grouping:** gap negatif dahulu dipaksa menjadi nol dan pencocokan memakai kotak union yang membesar. Ini memungkinkan fragmen sejajar atau rantai fragmen dari area berbeda menyatu. Helper baru membandingkan baris asli, memilih kandidat terdekat, mensyaratkan overlap dan koridor horizontal bersama, serta membatasi beda ukuran/rotasi dan jarak. Ambang preferensi tetap menjadi masukan dengan batas konservatif untuk mencegah penggabungan berlebihan. Garis kontras yang melintang di celah diperiksa sebagai indikasi batas panel/balon. Ini heuristik, bukan segmentasi kontur balon penuh; belum dievaluasi pada koleksi gambar komik nyata.
- **Posisi/wrapping:** renderer dahulu menghitung fit pada seluruh kotak OCR, menambah padding di luar kotak, lalu mempersempit dan membangun ulang layout. Akibatnya teks bisa terbungkus ulang, kotak membesar, dan menutupi tetangga. Lebar/tinggi sekarang tetap mengikuti kotak asli, padding diperhitungkan sebelum fit, dan layout tidak dipersempit lagi. Ukuran manual menjadi batas atas ketika ruang tidak cukup; clipping terakhir menjaga glyph/outline di dalam area konten. Spasi tambahan tetap 4 piksel dihapus agar tidak mendominasi teks kecil.
- **Shimmer:** loading elipsis diganti Canvas/LinearGradient Matcha atau slate-blue. Satu `ValueAnimator` linear 1.400 ms menggerakkan gradient kiri ke kanan untuk seluruh loading view; setiap frame hanya mengubah matrix dan menginvalidasi view. Animator dihentikan/dilepas ketika loading terakhir dihapus atau overlay dibersihkan. Loading tidak menerima sentuhan. Animasi sistem yang dinonaktifkan menghasilkan permukaan statis; API sebelum 26 memakai pemeriksaan skala animator sebagai fallback.
- **Penyebab delay OCR:** Auto sebelumnya menunggu lima recognizer secara berurutan (timeout OCR 7 detik per kandidat), menyisipkan jeda render 50 ms, dan menyampling setiap piksel untuk warna teks pada setiap baris meskipun deteksi warna dimatikan. Lima kandidat sekarang dievaluasi dengan maksimal dua native Task aktif, jeda buatan dihapus, dan sampling warna dilakukan setelah grouping, dibatasi sekitar 40 × 40 titik, serta dilewati bila deteksi warna teks tidak aktif. Sampling tepi juga dibatasi. Resolusi gambar dipertahankan untuk menjaga huruf kecil; peningkatan latensi nyata belum diukur di perangkat.
- **Lifecycle:** slot OCR baru dilepas oleh completion Task, bukan oleh pembatalan coroutine, sehingga scroll berulang tidak menumpuk OCR native tanpa batas. Waktu menunggu slot dibatasi 20 detik, download model 30 detik, dan keseluruhan pipeline 90 detik. Pembatalan parent tetap dipropagasikan. Bitmap/recognizer tetap dimiliki Task sampai completion. Callback `Task.await()` memakai executor langsung agar tidak mengantre di main thread. ID loading unik per pipeline mencegah cleanup pipeline lama menghapus loading baru; pembersihan ID proses memakai compare-and-set atomik. Timeout ditandai gagal, bukan selesai normal.
- **Capture/cleanup:** padding row-stride dipotong sebelum OCR, Image ditutup setelah konversi, dan capture lama tidak boleh membersihkan overlay baru melalui jalur error setelah pembatalan. Stop sistem/notifikasi langsung membatalkan capture/pipeline. Callback auto-clear, handler penyembunyian floating control, dan animasi kontrol ikut dibersihkan. Permission overlay/accessibility/MediaProjection tetap melalui alur persetujuan sistem.
- **UI:** dialog dibatasi 90% tinggi layar dengan konten yang bisa digulir. Slider memiliki tinggi 48dp, ruang halo, label/nilai inline, dan jarak konsisten. Heading tampilan/grouping memperjelas bagian pengaturan; ukuran floating control memiliki nilai numerik. Membuka dialog tidak lagi mengubah preferensi hanya karena nilai slider ditampilkan/dibulatkan. Tiga key baru ditambahkan ke kedua katalog sumber dan disalin oleh `copyI18nAssets`.

### Verifikasi dan batas

Pemeriksaan dijalankan dengan JDK 17, Gradle Wrapper dan SDK 34. Minimum API 24, target API 34, JVM 17, versi, signing dan workflow rilis tetap.

| Pemeriksaan final | Hasil |
| --- | --- |
| `bash ./gradlew spotlessApply spotlessCheck --no-daemon` | Lulus |
| `bash ./gradlew testDebugUnitTest assembleDebug --no-daemon` | Lulus; 21 test, 0 gagal/error |
| `bash ./gradlew lintRelease --no-daemon` | Lulus; 0 error, 73 warning |
| Parsing XML, kesamaan key/placeholder/sumber-aset, `git diff --check` | Lulus; 127 key per katalog |

Sembilan test baru mencakup penggabungan baris tengah, dialog berdampingan, gap/SFX terpisah, rantai diagonal, kotak union yang menjembatani, separator/rotasi, urutan baca/geometri kosong, slot native yang tetap ditempati setelah pembatalan, serta penunggu yang dibatalkan/cleanup berulang. Test resolusi bahasa yang sudah ada tetap lulus. Lint sempat menemukan penggunaan `android:tint` pada tombol tutup; atribut diperbaiki menjadi `app:tint` dan lint dijalankan ulang hingga lulus. Warning yang tersisa mencakup dependensi, hardcoded fallback UI, alokasi renderer, API lama dan aksesibilitas; tidak disembunyikan atau dimasukkan baseline baru.

Laporan unit test tersedia di `app/build/reports/tests/testDebugUnitTest/`, lint di `app/build/reports/lint-results-release.html`, dan APK debug di `app/build/outputs/apk/debug/`.

`adb devices` tidak menampilkan perangkat/emulator. Visual aktual Light/Dark, frame shimmer, performa OCR/model nyata, scroll/pause/resume, izin, dan rendering API 24/25 serta Android 14 belum diverifikasi di perangkat. Script audit browser dari skill UI/motion tidak berlaku pada Android Canvas native. Tidak ada screenshot atau penilaian visual independen yang diklaim, dan tidak ada request provider berbayar/berkredensial yang dijalankan. Native Task ML Kit yang hang tidak dapat dihentikan oleh coroutine; slot dan resource-nya tetap ditahan sampai completion untuk menghindari use-after-recycle, sementara pipeline pemanggil berhenti pada timeout.

## UI terstruktur, pengaturan kondisional, dan seleksi Manual — 6 Desember 2026

### Struktur dan interaksi

- Halaman utama memisahkan bahasa sumber/tujuan, pemicu Otomatis/Manual, mesin Offline/Online, tampilan, paket bahasa, dan izin. Kartu mengikuti Matcha/Midnight Blue yang sudah ada, margin antarkartu 12dp dan padding isi 16dp; padding bawah konten tetap 128dp. Tombol kustomisasi overlay membuka Settings yang sama dengan toolbar.
- Settings mengelompokkan pemicu, tampilan overlay, perataan teks, grouping dialog, kontrol overlay/mengambang, dan preferensi aplikasi. Nilai tersembunyi tetap tersimpan. Perubahan visibilitas memakai transition native Fade/ChangeBounds 160ms yang dapat diinterupsi; skala animator sistem nol melewati animasi.
- Online menampilkan provider; provider Default menyembunyikan key, base URL, model, format API, endpoint dan parameter API. Instruction custom hanya muncul pada style Custom. Endpoint dan temperature berada di bagian Advanced yang dapat dibuka/ditutup. Semua konfigurasi online berada di bawah grup Online sehingga tersembunyi pada Offline.
- Delay inactivity hanya terlihat pada Otomatis; petunjuk/aksi pilih area hanya pada Manual. Warna teks manual tersembunyi ketika deteksi warna aktif; ukuran teks manual tersembunyi ketika Auto Text Fit aktif. Transparent menampilkan outline dan Smart Eraser, serta menyembunyikan opacity/radius/border latar yang tidak dipakai renderer. Menampilkan field kembali tidak mereset nilainya.
- Ikon vector 24dp mengganti ikon framework pada toolbar, mulai/hentikan layanan, status izin, dialog Settings, dan diagnostik. Ikon tambahan meliputi mode Otomatis, pilih area, jeda/lanjutkan, ulang, drag, paket, download, dan hapus. Toolbar memakai tint tema eksplisit; kontrol overlay memakai accent Matcha/Midnight Blue, state disabled redup, dan content description terlokalisasi. Kontrol mengambang kini berupa strip draggable dengan aksi mode, pilih area (Manual), pause/resume, stop dan pegangan drag. Target sentuh minimal 48dp, selektor 56dp; ukuran kontrol dibatasi agar strip muat pada layar telepon biasa.

### Alur Manual dan lifecycle

1. Pilih Manual di halaman utama atau kontrol mengambang; preferensi pemicu terpisah dari preferensi Offline/Online. Pemicu accessibility yang masih mengantre memeriksa mode/pause/seleksi lagi sebelum mengirim capture; service memeriksa ulang sebelum menerima pemicu otomatis.
2. Ketuk Pilih area. Selektor sementara menerima drag di layar, mengizinkan drag ulang atau reset, dan menyediakan konfirmasi/batal serta tombol Back. Seleksi minimal 24dp mencegah tap atau kotak terlalu kecil; arah drag dinormalisasi, koordinat nonfinite ditolak, dan batas piksel dijepit ke frame.
3. Konfirmasi melepas window selektor dan menyembunyikan kontrol sebelum mengambil frame baru. Frame sebelumnya dibuang; capture menunggu 160ms dan mencoba frame baru hingga sepuluh kali dengan interval 40ms. Bitmap dipotong di dispatcher IO tanpa padding row-stride; hanya crop masuk OCR/terjemahan. Offset crop dan inset status bar dibawa ke loading/hasil agar kotak tetap pada area asal. Tidak ada file capture yang disimpan.
4. Batal, perubahan mode, pause, stop, penghentian MediaProjection, perubahan layar accessibility, atau rotasi membatalkan pekerjaan dan melepas selektor. Capture/pipeline memakai pembatalan yang sudah ada; kontrol dipulihkan sesudah capture dengan pemeriksaan generasi agar cleanup lama tidak mengganggu seleksi baru. Bitmap/Image mengikuti kepemilikan pipeline/native Task yang sudah ada. Ketika frame tidak tersedia, pengguna mendapat pesan untuk mengulang.
5. Rotasi ke orientasi berbeda menjeda layanan dan meminta stop/start dengan persetujuan rekaman baru; sesi MediaProjection lama tidak dipakai ulang dengan dimensi/koordinat baru. Pemeriksaan orientasi juga dilakukan sebelum membuka selektor dan sebelum handoff bitmap.

### Verifikasi dan batas

JDK 17, Gradle Wrapper dan SDK 34 digunakan. minSdk 24, targetSdk 34, JVM 17, versi, signing, endpoint provider, serta workflow rilis tetap.

- `bash ./gradlew spotlessApply spotlessCheck --no-daemon`: lulus setelah membagi deklarasi settings pipeline yang melewati batas 200 karakter. Format file Kotlin yang tidak terkait tidak diubah.
- `bash ./gradlew testDebugUnitTest assembleDebug --no-daemon`: lulus; 30 test, 0 gagal/error, APK debug universal dan per ABI tersedia.
- `bash ./gradlew lintRelease --no-daemon`: lulus; 0 error, 70 warning. Warning tersisa mencakup API lama, dependensi, fallback string XML, renderer dan aksesibilitas; alokasi RectF baru di selektor telah dihapus. Tidak ada baseline atau suppression baru.
- Katalog Inggris/Indonesia memiliki 151 key, tanpa duplikasi, placeholder sesuai, dan aset sama persis dengan sumber setelah `copyI18nAssets`. XML dan whitespace patch diperiksa.
- Test tambahan meliputi default/round trip/persistensi mode, isolasi terhadap mesin online dan preferensi tersembunyi, seluruh kombinasi guard pemicu otomatis, conditional settings, drag terbalik, clamp batas frame, kotak kecil/kosong, dimensi invalid, NaN/infinity, serta offset crop ke overlay dan inset status bar.

`adb devices` kosong. Tidak ada klaim pengujian visual Light/Dark, seleksi sentuh, permission, OCR/provider nyata, pause/resume/scroll, capture Android 14, atau rendering API 24/25 di perangkat. Screenshot, review visual independen, dan UX walkthrough perangkat belum tersedia; audit browser Oil UI/Oil Motion tidak berlaku pada Android Views/Canvas. Pengujian otomatis helper tidak membuktikan integrasi MediaProjection pada perangkat. Seluruh persetujuan overlay, accessibility dan screen recording tetap melalui sistem Android.
