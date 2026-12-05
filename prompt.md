# Tugas Pengembangan & Penyempurnaan Screen Translator (`com.rocat.translator`)

Baca dan patuhi seluruh aturan kerja di `AGENTS.md` serta temuan teknis di `ANALISIS_PROYEK.md` sebelum melakukan perubahan apa pun. Pastikan setiap perubahan terstruktur, menjaga kompatibilitas (`minSdk 24`, `targetSdk 34`, JVM target 17), dan sinkron dengan katalog bahasa `i18n/en/strings.xml` serta `i18n/in/strings.xml`.

---

## 1. Perombakan Total UI/UX (Modern, Chill & Skill-Driven)

Gunakan skill UI yang tersedia (`oil-ui` atau skill desain UI terpasang) sebagai panduan standar desain antarmuka agar UI/UX jauh lebih modern, *chill*, rapi, dan ergonomis.

- **Tema Terang (Light Theme — Green Tea Palette):**
  - Terapkan palet warna **Green Tea / Matcha** yang lembut, menenangkan, dan modern (misalnya latar belakang *soft cream/off-white* bernuansa hijau teh pucat `#F4F8F4` / `#EDF4EE`, permukaan *card* `#FFFFFF` atau `#E6EFE8` dengan *border* halus `#C8DEC9`, aksen utama *matcha/green tea* `#4A7C59` atau `#3B6E4C`, serta teks kontras gelap `#1B2B20` agar nyaman dibaca tanpa menyilaukan mata).
- **Tema Gelap (Dark Theme — Deep Cool Blue Palette):**
  - Terapkan palet warna gelap bernuansa **kebiruan (Deep Slate / Midnight Blue)** yang *chill* (misalnya latar belakang utama `#0D141F` / `#101826`, permukaan *card* elevasi `#162233` / `#1D2C42` dengan *border* halus `#283B54`, aksen utama *cool cyan-blue* `#5B9BD5` / `#64B5F6`, serta teks kontras lembut `#E6EEF8`).
- **Perbaikan Layout & Komponen:**
  - Rapikan hierarki visual, *spacing*, *corner radius* (buat lebih membulat dan modern seperti 16dp–20dp), tipografi, *segmented button* (Appearance & Translation Mode), *dropdown* pemilihan bahasa, serta tombol aksi utama (*Start/Stop Service* FAB/Bottom Bar) agar tidak bertabrakan dengan daftar model di bagian bawah layar.
  - Perbarui juga tampilan *floating overlay* (tombol kontrol melayang, *loading bubble*, dan kotak hasil terjemahan di layar) agar konsisten mengikuti tema Green Tea (Light) / Cool Blue (Dark) serta tampak bersih, modern, dan tidak mengganggu konten komik/layar yang sedang dibaca.

---

## 2. Cek Dokumentasi & Perbaikan Manajemen Package Bahasa / MTL (Custom Download & Delete)

Periksa dokumentasi resmi Google ML Kit (Translation `TranslateRemoteModel` / `RemoteModelManager` dan Text Recognition / OCR) serta pisahkan dengan jelas status modul OCR dan model terjemahan offline (sesuai catatan prioritas di `ANALISIS_PROYEK.md`).

- **Custom Package Manager (Download & Hapus per Bahasa):**
  - Jangan hanya menyediakan tombol *"Download All Missing Models"*. Buat daftar/manajer package bahasa yang interaktif dan fleksibel.
  - Pengguna harus dapat **mengunduh (download) package bahasa tertentu secara custom** satu per satu sesuai kebutuhan (misalnya Japanese, Korean, Chinese, Devanagari, English/Latin, Indonesian, dan bahasa relevan lainnya), lengkap dengan indikator status (*Installed*, *Not Installed*, *Downloading...* beserta *progress*/loading state, atau *Failed*).
  - Pengguna harus dapat **menghapus (delete) package bahasa** yang sudah terpasang untuk menghemat penyimpanan, disertai dialog konfirmasi singkat.
  - Tambahkan fitur pencarian atau filter bahasa (opsional namun sangat membantu UX jika daftar bahasa diperluas) dan pastikan state UI langsung diperbarui secara reaktif setelah proses download atau delete selesai.

---

## 3. Perbaikan Bug Translator & Default Auto-Detect

- **Aktifkan Auto-Detect Secara Default:**
  - Set pengaturan default **Source Language** ke **Auto-Detect** saat aplikasi pertama kali dijalankan atau jika belum ada preferensi tersimpan.
- **Perbaiki Alur & Bug pada `TranslationEngine` / Pipeline:**
  - Audit dan perbaiki bug saat mode **Auto-Detect** digunakan (termasuk penanganan ketika bahasa sumber belum terunduh di mode offline, pemetaan kode bahasa hasil ML Kit Language Identification ke kode model terjemahan & OCR, serta pencegahan *race condition* atau hasil terjemahan kosong/tertukar).
  - Pastikan pengelolaan lifecycle `Image`, `Bitmap`, `Recognizer`, `Translator`, serta pembatalan coroutine saat scroll/pause/clear overlay berjalan bersih tanpa *memory leak* maupun overlay nyangkut.
  - Tambahkan *unit/regression test* untuk memverifikasi default Auto-Detect, resolusi bahasa, dan penanganan error.

---

## 4. Perluasan Mode Online (Gemini API, Multi-Provider & Custom Response / Completions)

Periksa struktur provider jaringan di package `online` dan perluas dukungannya:

- **Dukungan Multi-Provider & API Gemini:**
  - Tambahkan dukungan resmi untuk **Google Gemini API** (serta pastikan provider populer lain seperti OpenAI / OpenAI-Compatible Endpoint tetap didukung dengan rapi).
  - Sediakan pemilihan **Provider** dan **Model** (termasuk opsi input nama model secara custom, misalnya `gemini-2.5-flash`, `gemini-2.5-pro`, atau model custom lainnya), serta penyimpanan API Key yang aman di pengaturan lokal (jangan pernah hardcode API key di source code atau log).
- **Custom Mode Response / Completions:**
  - Tambahkan pengaturan **Custom Mode Response / Completions** di menu pengaturan Online Mode, yang memungkinkan pengguna mengatur:
    1. **Mode Pemrosesan / Gaya Terjemahan (Preset & Custom System Prompt / Instruction):** Misalnya mode *Natural / Casual*, *Comic / Manga SFX & Dialogue*, *Literal / Akurat*, atau **Custom Prompt** bebas sesuai keinginan pengguna.
    2. **Format / Mode Completions & Endpoint:** Pilihan format standar (misalnya *Chat Completions* / *GenerateContent* / *Structured JSON Batch*) dan kemampuan menyesuaikan *Custom Base URL / Endpoint* (untuk proxy atau self-hosted LLM yang kompatibel dengan OpenAI/Gemini).
    3. **Parameter Generasi (Opsional / Collapsible Advanced Settings):** Seperti *Temperature* dan penanganan *batch* teks OCR agar respons akurat, cepat, dan tidak merusak urutan blok teks overlay.

---

## 5. Lokalisasi (`i18n`) & Verifikasi Akhir

- Tambahkan seluruh string UI baru ke `i18n/en/strings.xml` dan `i18n/in/strings.xml` (jangan lupa sinkronisasi asset `copyI18nAssets`).
- Pastikan seluruh layout XML valid untuk API 24–34, tidak ada teks terpotong, dan navigasi antara layar utama, Model Manager, dan Settings terasa mulus.
- Jalankan verifikasi sesuai `AGENTS.md`:
  - `bash ./gradlew spotlessApply spotlessCheck --no-daemon`
  - `bash ./gradlew testDebugUnitTest assembleDebug --no-daemon`
  - `bash ./gradlew lintRelease --no-daemon`
- Laporkan ringkasan perubahan, hasil pengujian, serta kendala lingkungan jika ada.
