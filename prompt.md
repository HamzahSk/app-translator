# Perbaikan Auto-Hide Popup, Ikon Mode & Alur Sekali Pakai Manual — Screen Translator (`com.rocat.translator`)

Baca dan patuhi seluruh aturan kerja di `AGENTS.md`[span_3](start_span)[span_3](end_span) serta rujuk `ANALISIS_PROYEK.md`[span_4](start_span)[span_4](end_span) dan `PENYEMPURNAAN_2.md`[span_5](start_span)[span_5](end_span) sebelum mengubah kode. Pertahankan `minSdk 24`, `targetSdk 34`, JVM target 17, serta sinkronisasi katalog bahasa `i18n/en/strings.xml` dan `i18n/in/strings.xml`[span_6](start_span)[span_6](end_span)[span_7](start_span)[span_7](end_span).

---

## 1. Fitur Auto-Hide & Bentuk Popup Mengambang per Mode

Pastikan perilaku *auto-hide* pada kontrol mengambang (*floating control*) tetap ada dan bekerja secara jelas sesuai mode yang aktif:

- **Mode Otomatis (Auto):**
  - Saat tidak disentuh/digunakan (setelah *timeout* singkat/tidak aktif), kontrol mengambang melakukan *auto-hide* menempel/mengintip ke samping pinggir layar (kiri atau kanan sesuai sisi terakhirnya) agar tidak menghalangi layar.
  - Gunakan ikon **play button** (segitiga *play* yang bersih dan jelas) sebagai penanda/tombol *collapsed* pada mode Otomatis.
  - Ketika tombol *collapsed* ditekan/diklik, popup/fitur kontrol mode Otomatis muncul kembali sehingga pengguna bisa mengakses aksi-aksinya.
- **Mode Manual:**
  - Gunakan ikon **shape / kuas (brush/shape)** yang jelas sebagai penanda/tombol pada mode Manual.
  - Perilaku *auto-hide* / *collapsed* pada mode Manual dibuat berbeda (misalnya menyatu/menepi sebagai *handle* ringkas dengan ikon *shape*/kuas yang tidak mengganggu area baca).
  - Ketika ditekan/diklik, popup/fitur kontrol mode Manual tampil untuk memunculkan opsi/aksi mode Manual.

---

## 2. Alur Interaksi Sekali Pakai (One-Shot) pada Mode Manual

- **Geser / Tarik ke Area Target & Sesuaikan Shape:**
  - Saat pengguna ingin menerjemahkan di mode Manual, pengguna menggeser/menarik *cursor* / sentuhan ke area layar yang ingin diterjemahkan untuk membentuk *shape* / kotak area seleksi, lalu menyesuaikan ukurannya jika perlu.
- **Bersifat Sekali Pakai (Auto-Dismiss Setelah Selesai):**
  - Setelah proses seleksi dan terjemahan area tersebut dijalankan/selesai, *shape* seleksi maupun *state* aktifnya hilang/tertutup otomatis (sekali pakai).
  - Jika pengguna ingin menerjemahkan area lain lagi, pengguna menggeser/memilih ulang dari awal lagi, bukan membiarkan *shape* seleksi lama terus menempel di layar.
  - Pastikan pembersihan *view*, *touch listener*, *window*, dan *state* seleksi berjalan bersih saat selesai, dibatalkan, di-*pause*, atau layanan dihentikan.

---

## 3. Lokalisasi (`i18n`), Pengujian & Verifikasi

- Tambahkan atau perbarui *string* UI dan *content description* yang relevan pada `i18n/en/strings.xml` dan `i18n/in/strings.xml` (pastikan jumlah *key*, *placeholder*, dan sinkronisasi aset `copyI18nAssets` tetap sesuai)[span_8](start_span)[span_8](end_span)[span_9](start_span)[span_9](end_span).
- Tambahkan/perbarui *unit test* untuk *state* *auto-hide* per mode (Otomatis vs Manual), *state* seleksi sekali pakai (*one-shot*) pada mode Manual, dan pembersihan *state* terkait.
- Jalankan verifikasi sesuai `AGENTS.md`[span_10](start_span)[span_10](end_span):
  - `bash ./gradlew spotlessApply spotlessCheck --no-daemon`[span_11](start_span)[span_11](end_span)[span_12](start_span)[span_12](end_span)
  - `bash ./gradlew testDebugUnitTest assembleDebug --no-daemon`[span_13](start_span)[span_13](end_span)[span_14](start_span)[span_14](end_span)
  - `bash ./gradlew lintRelease --no-daemon`[span_15](start_span)[span_15](end_span)[span_16](start_span)[span_16](end_span)
- Laporkan perubahan perilaku *auto-hide* tiap mode, ikon yang dipakai, alur seleksi *one-shot* mode Manual, hasil pengujian, serta batasan pengujian tanpa perangkat/emulator[span_17](start_span)[span_17](end_span).
