# Penataan UI Terstruktur, Pengaturan Kondisional, Ikon Tombol & Mode Manual — Screen Translator (`com.rocat.translator`)

Baca dan patuhi seluruh aturan kerja di `AGENTS.md` serta rujuk `ANALISIS_PROYEK.md` dan `PENYEMPURNAAN.md` sebelum mengubah kode. Pertahankan `minSdk 24`, `targetSdk 34`, JVM target 17, serta sinkronisasi katalog bahasa `i18n/en/strings.xml` dan `i18n/in/strings.xml`.

---

## 1. Struktur UI yang Lebih Terarah & Pengaturan Kondisional (Conditional Settings)

- **Organisasi Halaman & Menu Berdasarkan Fitur:**
  - Susun ulang struktur UI di halaman utama dan layar/dialog pengaturan agar pengelompokan fitur lebih jelas, terarah, dan tidak bercampur aduk antara konfigurasi bahasa, mode pemicu/terjemahan, tampilan/overlay, manajemen paket bahasa, dan status izin/layanan.
  - Gunakan *section header* yang ringkas, kartu/grup yang rapi dengan jarak konsisten, serta alur navigasi yang mudah dipahami pengguna.
  - Pastikan semua elemen tetap nyaman diakses di tema terang (Matcha/Green Tea) maupun tema gelap (Midnight Blue) dengan *padding* bawah yang aman agar tidak tertutup kontrol layanan.
- **Pengaturan Kondisional (Hanya Muncul Saat Fitur Diaktifkan):**
  - Audit seluruh pengaturan di aplikasi dan sembunyikan (`GONE`) opsi/field turunan apabila fitur induk atau toggle terkait sedang tidak aktif/tidak dipilih.
  - Contoh yang wajib diperhatikan (dan terapkan pola serupa pada pengaturan lain yang bergantung pada mode/toggle):
    - Pengaturan/opsi khusus **Mode Online** (provider, model/custom model, API key, endpoint, mode response/completions, prompt, parameter lanjutan) hanya tampil relevan ketika mode **Online** aktif.
    - Pengaturan/opsi khusus **Mode Otomatis** (seperti jeda/delay *inactivity* atau pemicu otomatis) hanya tampil saat mode **Otomatis** aktif, sedangkan opsi khusus **Mode Manual** hanya tampil saat mode **Manual** aktif.
    - Pada **Overlay Customization**, opsi turunan seperti *Text color (#RRGGBB)* hanya muncul saat *Auto-Detect Source Text Color* dimatikan (`OFF`), atau *Outline color* / pengaturan khusus *Transparent Mode* menyesuaikan status toggle terkaitnya (termasuk memastikan nilai default/tersimpan tetap konsisten saat disembunyikan atau ditampilkan kembali).
  - Animasi/transisi visibilitas antar-section atau *field* kondisional dibuat halus namun tetap ringan dan tidak membuat *layout* melompat secara kasar.

---

## 2. Perbaikan & Penggantian Ikon Tombol (Modern, Jelas & Konsisten)

- **Perbarui Ikon Tombol & Kontrol:**
  - Tinjau seluruh ikon pada tombol aksi utama, *toolbar*/header, *floating control*, tombol mode **Otomatis / Manual**, tombol *pause/resume/stop*, tombol tutup/aksi dialog, serta kontrol lainnya.
  - Ganti ikon bawaan/generik yang kurang sesuai atau tampak kasar dengan *vector drawable* yang lebih bersih, modern, dan mudah dikenali maknanya.
  - Pastikan ukuran ikon (*size*), *touch target* (minimal 48dp untuk tombol interaktif), *padding*, dan *tint* warna (`app:tint`) konsisten di tema **Light** maupun **Dark**.

---

## 3. Penambahan Mode Manual (Pilih Area Sendiri) & Mode Otomatis

- **Dua Mode Alur Kerja (Otomatis & Manual):**
  - Sediakan pilihan mode yang jelas antara **Otomatis** dan **Manual** (dapat diakses/diatur dari UI aplikasi dan/atau kontrol cepat layanan):
    1. **Mode Otomatis:** Pertahankan alur yang sudah ada (deteksi/pemicu otomatis via *inactivity*/perubahan layar, OCR, *grouping* balon, dan *rendering overlay* otomatis).
    2. **Mode Manual:** Memungkinkan pengguna **memilih/menggambar area (region/kotak seleksi) secara langsung di layar** yang ingin diterjemahkan saja, tanpa menerjemahkan seluruh layar secara otomatis.
- **Alur Interaksi Mode Manual:**
  - Saat mode Manual aktif dan dipicu (misalnya dari tombol/aksi *floating control* atau *trigger* manual), tampilkan *overlay* pemilih area di atas layar yang memungkinkan pengguna menyeret/menentukan *bounding box* area target (serta *adjust*/ulangi pilihan atau batalkan dengan mudah).
  - Setelah area dipilih, ambil *frame* pada area tersebut (dengan memperhatikan batas/koordinat layar & *lifecycle* `MediaProjection`/bitmap secara aman), jalankan OCR + terjemahan khusus pada area terpilih, lalu tampilkan hasilnya pada *overlay*.
  - Pastikan *touch event* pemilih area hanya aktif saat mode seleksi sedang dibuka dan dilepas/dibersihkan dengan rapi setelah selesai, dibatalkan, di-*pause*, atau layanan dihentikan.

---

## 4. Lokalisasi (`i18n`), Pengujian & Verifikasi

- Tambahkan seluruh *string* UI baru untuk struktur fitur, pengaturan kondisional, dan mode **Otomatis / Manual** ke `i18n/en/strings.xml` dan `i18n/in/strings.xml` (pastikan jumlah *key*, *placeholder*, dan sinkronisasi aset `copyI18nAssets` tetap sesuai).
- Tambahkan *unit test* untuk logika pemilihan mode Otomatis/Manual, visibilitas pengaturan kondisional, validasi/normalisasi koordinat area seleksi, dan perilaku terkait.
- Jalankan verifikasi sesuai `AGENTS.md`:
  - `bash ./gradlew spotlessApply spotlessCheck --no-daemon`
  - `bash ./gradlew testDebugUnitTest assembleDebug --no-daemon`
  - `bash ./gradlew lintRelease --no-daemon`
- Laporkan ringkasan struktur UI baru, daftar pengaturan kondisional, perubahan ikon tombol, cara kerja mode Manual, hasil pengujian, serta batasan jika pengujian dilakukan tanpa perangkat/emulator.
