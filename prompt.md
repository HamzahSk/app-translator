# Perbaikan Bug & Penyempurnaan Lanjutan — Screen Translator (`com.rocat.translator`)

Baca dan patuhi seluruh aturan kerja di `AGENTS.md` serta rujuk `ANALISIS_PROYEK.md` dan `PENYEMPURNAAN.md` sebelum mengubah kode. Pertahankan `minSdk 24`, `targetSdk 34`, JVM target 17, serta sinkronisasi katalog bahasa `i18n/en/strings.xml` dan `i18n/in/strings.xml`.

---

## 1. Perbaikan Bug Auto-Detect di Mode Light

- **Masalah:** Pada mode **Light** (tema Green Tea/Matcha), opsi *Auto-Detect* tidak muncul atau tidak terlihat jelas, padahal di mode **Dark** muncul.
- **Tugas:**
  - Telusuri penyebab hilangnya/tidak munculnya *Auto-Detect* pada mode Light (cek apakah ada *filter* item spinner/dropdown, *color/tint* teks yang sama dengan latar belakang, visibilitas *view*, atau *state* saat *theme/locale* berubah).
  - Pastikan opsi *Auto-Detect* selalu tersedia, terlihat jelas, dan berfungsi konsisten di mode **Light** maupun **Dark**.

---

## 2. Perbaikan Pengelompokan Teks & Kesesuaian Balon Percakapan (Mode Auto)

- **Masalah:** Pengelompokan blok teks komik/layar pada mode *Auto* masih kurang sesuai—balon percakapan terpecah, bergeser, atau menumpuk di area yang tidak pas (seperti terlihat pada hasil *overlay* komik).
- **Tugas:**
  - Audit ulang algoritma *grouping* / penggabungan blok teks OCR serta kalkulasi posisi & ukuran kotak/balon hasil terjemahan.
  - Kelompokkan baris/blok teks yang berada dalam satu balon percakapan atau area dialog yang sama secara lebih akurat (perhatikan jarak vertikal/horizontal, alignment, batas balon/kontur jika tersedia, dan hindari menggabungkan teks antar-panel atau *sound effect*/label acak yang terpisah jauh).
  - Pastikan posisi, ukuran, dan *wrapping* teks di dalam *overlay* mengikuti area balon/teks asli dengan rapi dan tidak keluar/menutupi bagian yang tidak semestinya.

---

## 3. Animasi Canvas Loading dengan Efek Shimmer (Gradasi Bergerak Kiri ke Kanan)

- **Tugas:**
  - Ganti/perbarui tampilan *loading* pada *canvas overlay* dengan **efek shimmer** (animasi *linear gradient* yang menyapu/bergerak mulus dari kiri ke kanan) di area blok/balon yang sedang diproses.
  - Sesuaikan warna *shimmer* agar selaras dengan tema aktif (nuansa *matcha/green tea* lembut pada Light Mode dan *deep blue/slate* pada Dark Mode) serta tetap ringan di *main thread* (gunakan `ValueAnimator` / *render thread* yang aman dan hentikan/bersihkan animasi saat *overlay* di-clear, di-pause, atau di-destroy).

---

## 4. Audit Alur Pipeline & Penyebab Delay Analisis OCR

- **Masalah:** Analisis OCR terasa terlalu lambat / *delay*, dan ada kemungkinan proses yang tidak berakhir dengan benar atau konfigurasi/parameter yang kurang tepat.
- **Tugas:**
  - Telusuri seluruh alur sejak *capture* layar (`ScreenCaptureService`) -> konversi *frame*/bitmap -> *pre-processing* -> ML Kit OCR -> *language identification* -> *grouping* -> *translation* -> *rendering overlay*.
  - Identifikasi dan perbaiki penyebab *delay* serta proses yang menggantung atau tidak selesai dengan benar, misalnya:
    - Antrean / *job* lama yang tidak terbatalkan saat *frame* baru masuk atau saat *inactivity/scroll* terpicu.
    - Ukuran *bitmap* / *downscaling* / konversi format gambar yang terlalu berat sebelum masuk OCR.
    - Konfigurasi *recognizer*/model atau *dispatcher*/thread yang membuat antrean menumpuk.
    - *Callback* / *listener* / *coroutine* yang tidak selesai atau tidak di-*cancel* pada *timeout* / *error* / *pause* / *stop*.
  - Pastikan setiap *run* analisis memiliki *lifecycle* yang jelas, cepat merespons, dan bersih saat dihentikan.

---

## 5. Penyesuaian UI Tambahan (Overlay Customization & Layar Lainnya)

- **Perapian Panel Overlay Customization & UI Lainnya:**
  - Tinjau ulang *layout* pengaturan (termasuk *Overlay Customization* dan halaman/komponen UI lainnya) agar tampak lebih *chill*, modern, dan proporsional.
  - Perhatikan detail visual seperti *slider* yang terpotong/tidak sejajar di ujung, label/nilai yang mepet, jarak antar-kontrol, konsistensi *card* & *input field*, serta pastikan seluruh string baru sudah ada di `i18n/en/strings.xml` dan `i18n/in/strings.xml` (dan tersinkron lewat `copyI18nAssets`).

---

## 6. Verifikasi & Laporan

- Tambahkan *unit/regression test* untuk perubahan logika *grouping*/resolusi bahasa/pembatalan pipeline jika memungkinkan.
- Jalankan:
  - `bash ./gradlew spotlessApply spotlessCheck --no-daemon`
  - `bash ./gradlew testDebugUnitTest assembleDebug --no-daemon`
  - `bash ./gradlew lintRelease --no-daemon`
- Laporkan temuan akar masalah (terutama penyebab *delay* OCR dan bug mode Light), perubahan yang dilakukan, serta hasil pengujian.
