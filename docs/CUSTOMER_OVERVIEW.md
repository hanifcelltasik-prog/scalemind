# Review Proyek & Overview Fitur — ScaleMind

> **Pengembang:** Samsara HomeLab · **Versi:** `1.0.0` · **Perangkat Timbangan:** `Scale-SamHL32D` (ESP32 WROOM Classic) · **Paket Android:** `com.samsarahomelab.scalemind`

Dokumen ini merupakan panduan resmi penjelasan produk **ScaleMind** untuk kebutuhan presentasi, demo, dan komunikasi kepada pelanggan maupun calon mitra. Seluruh fitur yang dicantumkan mengacu pada implementasi aktual di repositori saat ini.

---

## 1. Ringkasan Eksekutif

**ScaleMind** adalah ekosistem **timbangan pintar berbasis ESP32** yang dipadukan dengan **aplikasi Android pendamping berbasis AI suara & visual**. Bukan sekadar penunjuk angka gram di layar, ScaleMind dirancang seperti *asisten kerja cerdas* di meja produksi, kedai kopi, dapur, toko, maupun bengkel kreatif.

### Masalah yang Diselesaikan
- **Repot menyentuh layar saat bekerja:** Tangan yang basah, berminyak, atau kotor menyulitkan pengoperasian timbangan digital biasa.
- **Pencatatan & perhitungan manual rawan salah:** Menghitung harga per ons/kg, memotong berat wadah (*tare*), membagi rasio resep, atau mencatat hasil timbang satu per satu memakan waktu dan berisiko *human error*.
- **Ketergantungan penuh pada internet:** Banyak perangkat pintar lumpuh total ketika sinyal Wi-Fi atau paket data tidak stabil.
- **Risiko keamanan & kalibrasi:** Sistem otomasi yang tidak dibatasi dapat mengganggu akurasi timbangan.

### Nilai Jual Utama (USP)
1. **Tetap Jalan 100% Offline:** Seluruh fungsi timbangan, pencatatan, kalkulasi harga, hingga asisten suara dasar berjalan **tanpa internet dan 0 biaya token**.
2. **Bebas Pilih Kecerdasan AI:** Mendukung 3 mode AI (*Offline Deterministik*, *Multi-Provider OpenAI-Compatible*, dan *Gemini Live Real-Time Voice*) — pelanggan bebas memilih opsi gratis, lokal, atau *cloud*.
3. **Kontrol Suara & Tombol Fisik:** Cukup tekan tombol fisik di unit timbangan atau bicara langsung (*Push-to-Talk* / *VAD*) untuk *tare*, catat berat, cek harga, atau jalankan resep.
4. **Aman & Terproteksi:** Perintah kalibrasi, reset pabrik, dan *firmware update* (OTA) **diblokir total dari kontrol AI** agar akurasi timbangan tetap terjaga.
5. **Cerdas Secara Proaktif & Visual:** Mampu mengenali pola kebiasaan, profil wadah, katalog harga, serta mendukung pengenalan objek via kamera langsung di perangkat (*on-device vision*).

---

## 2. Cocok untuk Siapa? (Use Cases per Segmen)

| Segmen Pelanggan | Manfaat Utama ScaleMind | Fitur Andalan yang Digunakan |
| :--- | :--- | :--- |
| **UMKM, Toko & Niaga** | Hitung harga otomatis dari berat bersih, kelola keranjang belanja, dan cetak/bagikan rekap transaksi dengan cepat. | Katalog harga (`/kg`, `/100g`, `/ons`, `/g`), *live price calculation*, keranjang & *checkout*, *smart vessel deduction*, riwayat *snapshot* & struk. |
| **Barista & Coffee Shop** | Pantau presisi seduhan *pour-over* dan rasio kopi secara konsisten tanpa bolak-balik mencatat manual. | Metrik seduh (`barista_get_brew_metrics`), laju aliran *flow rate* (`dm/dt`), timer, suhu air (dengan probe DS18B20 opsional), dan panduan resep. |
| **Kuliner & Bakery** | Ubah skala resep (*scaling*) secara otomatis dan ikuti langkah demi langkah dengan panduan suara. | *Baker's formula*, *Recipe Runner* interaktif dari catatan, notifikasi *smart beep*, dan pencatatan berat aktual tiap langkah. |
| **Maker & Workshop Resin** | Hitung rasio campuran resin/hardener secara presisi dan pantau risiko panas berlebih. | Kalkulator rasio resin (`maker_calc_resin_ratio`) dan indikator risiko termal (`maker_get_thermal_risk`). |
| **Gudang & Industri Ringan** | Percepat penghitungan jumlah komponen kecil (*piece counting*) berbasis berat satuan. | Estimasi jumlah kepingan (`industrial_estimate_pieces`), profil wadah otomatis, dan log riwayat pengukuran. |

---

## 3. Overview Fitur Lengkap

### A. 4-Cluster Workspace di Aplikasi Android
Antarmuka **ScaleMind** disusun dalam 4 ruang kerja utama yang saling terintegrasi:

1. **Assistant (Asisten AI Interaktif)**
   - Menampilkan avatar ekspresif **`AgentAvatarLcd`** bergaya layar OLED dengan ekspresi emosi dinamis (*tanpa panggilan AI tambahan*).
   - Mendukung interaksi suara dua arah dengan tombol **PTT (*Push-to-Talk*)**, **VAD** (*Voice Activity Detection* / deteksi suara otomatis), dan *barge-in* (memotong bicara agen kapan saja).
   - Transkrip percakapan, manajemen catatan & memori agen, serta tombol **Konfirmasi fisik** untuk setiap aksi yang menghapus data.

2. **Cockpit (Instrumen Timbangan Live)**
   - Pembacaan berat *real-time* (20 Hz), suhu DS18B20 (jika probe terpasang), laju aliran (*flow rate* `dm/dt`), dan timer.
   - Kontrol cepat: `TARE`/`ZERO`, `HOLD`, dan ganti satuan.
   - *Quick skill cards* untuk akses instan ke mode domain (Barista, Kuliner, Resin, Counter) serta riwayat pengukuran.

3. **Commerce / Niaga (Kasir & Kalkulasi Harga)**
   - Katalog barang lengkap dengan harga per satuan dasar (`/kg`, `/100g`, `/ons`, atau `/g`) dan alias nama barang.
   - Kalkulasi harga otomatis secara *live* saat barang diletakkan di atas timbangan.
   - *Smart vessel deduction* (pemotongan berat wadah otomatis dari profil wadah tersimpan).
   - Keranjang multi-item, *checkout*, dan penyimpanan riwayat *snapshot* yang siap diekspor/dibagikan.

4. **Library (Pustaka Pengetahuan Lokal)**
   - Penyimpanan terpusat untuk **Catatan**, **Memori Agen** (preferensi & kebiasaan pengguna), **Profil Wadah**, **Pola Timbangan**, dan **Resep**.
   - **Recipe Runner**: Ubah catatan resep menjadi panduan penimbangan langkah demi langkah lengkap dengan faktor skala (*scale factor*) dan progres aktual.

---

### B. 3 Mode Kecerdasan AI (Hybrid Pluggable — Opsi C)
Pelanggan dapat mengganti mesin AI sesuai kebutuhan anggaran, privasi, dan kondisi jaringan:

1. **Mode 1 — Offline Deterministik (`OfflineCommandBackend`)**
   - Bekerja **100% tanpa internet** dan **0 biaya token**.
   - Respons sangat cepat (**< 150 ms**) dengan *Text-to-Speech* lokal Bahasa Indonesia & Inggris.
   - Dilengkapi **Offline Intent Trainer**: pengguna dapat mengoreksi/melatih kalimat perintah sendiri agar asisten makin paham gaya bahasa lokal.
   - Berfungsi pula sebagai *fallback* otomatis jika koneksi AI *cloud* mengalami batas kuota (`429`) atau *timeout*.

2. **Mode 2 — Multi-Provider AI (`OpenAiCompatBackend`)**
   - Kompatibel dengan berbagai penyedia AI populer melalui preset siap pakai:
     - **Gratis / Dev Tier:** Groq *(mendukung Whisper STT untuk transkrip suara akurat)*, OpenRouter Free, Gemini REST, Cerebras, Mistral AI, NVIDIA NIM.
     - **Lokal / Kustom:** Dapat diarahkan ke server AI lokal maupun *endpoint* OpenAI-compatible lainnya.
   - Mendukung *multi-turn tool calling* (hingga 8 ronde), penghitung pemakaian token (*usage token meter*), serta opsi **Gemini Neural TTS** untuk suara yang lebih natural.
   - Tiap penyedia memiliki slot API key terenkripsi masing-masing sehingga aman saat berpindah-pindah model.

3. **Mode 3 — Gemini Live (`GeminiLiveBackend`)**
   - Percakapan suara dua arah secara *real-time* (audio PCM 16 kHz masuk / 24 kHz keluar) via WebSocket `BidiGenerateContent`.
   - Eksekusi *tool* secara `NON_BLOCKING` sehingga asisten tetap dapat berbicara dan merespons lancar sembari membaca atau menyimpan data timbangan.

> **Fleksibilitas Kontrol Token:** Pengguna dapat memilih cakupan tool AI: **`ALL`** (seluruh tool aman aktif), **`CONTEXTUAL`** (menyesuaikan konteks tab & percakapan), atau **`CORE`** (8 tool inti untuk penghematan token ekstrem).

---

### C. On-Device Computer Vision & Pelatihan Visual (`:core:vision`)
ScaleMind dilengkapi modul visi komputer yang berjalan langsung di perangkat Android:
- **Deteksi Objek Lokal:** Mendukung model **LiteRT / YOLO / SSD** dengan tampilan *bounding box overlay* langsung di pratinjau kamera.
- **Few-Shot Visual Training:** Menggunakan *MobileNetV3 embeddings* & pencocokan prototipe lokal agar pengguna dapat mengenalkan item baru langsung dari perangkat.
- **Pemicu Cerdas (*Event-Driven*):** Kamera dapat dipicu secara otomatis hanya ketika berat timbangan berubah dan sudah stabil, atau secara *on-demand* saat diminta pengguna/AI.

---

### D. Proactive Scale Intelligence
Sistem proaktif yang bekerja di latar belakang untuk menghemat langkah pengguna:
- Mempelajari pola berat, suhu, satuan, dan jam kerja yang sering digunakan.
- Mengenali wadah yang diletakkan di atas timbangan dari profil tersimpan (*container matching*) dan menawarkan pemotongan *tare* otomatis.
- Memunculkan banner saran kontekstual (*Global Proactive Banner*) tanpa menutupi atau mengganggu layar kerja aktif.

---

### E. Hardware Timbangan Pintar (`Scale-SamHL32D` — Firmware v1.3.0)
Unit timbangan dibangun dengan arsitektur **ESP32 Dual-Core** yang memisahkan tugas metrologi (pengukuran presisi) dari tugas komunikasi:
- **Pengukuran Stabil:** Sensor **HX711 80 SPS** dengan pemrosesan DSP khusus dan penyimpanan konfigurasi/kalibrasi aman di **NVS v3** (termasuk migrasi otomatis dan perlindungan *thermal drift*).
- **Probe Suhu Opsional:** Dukungan sensor **DS18B20** (via RMT 1-Wire) untuk aplikasi kopi, kuliner, dan resin.
- **Tombol Interaksi Fisik (GPIO 27)** untuk kerja *hands-free*:
  - **Tekan singkat (short press):** Memicu **Voice PTT** di aplikasi Android.
  - **Tekan ganda (double press):** Eksekusi **`TARE` lokal** langsung di unit timbangan.
  - **Tekan tahan (long press):** Mengaktifkan ulang *discoverable/advertising* Bluetooth bila koneksi terputus.
- **Indikator LED Status:** Lampu LED terpisah untuk status koneksi Bluetooth (GPIO 2) dan probe suhu DS18B20 (GPIO 15).
- **Deteksi Gangguan Otomatis:** Memberi peringatan instan ke aplikasi apabila terjadi sensor HX711 terputus (`hx`), beban berlebih/*overload* (`ovl`), atau saturasi ADC (`sat`).

---

### F. Desain Antarmuka & Kenyamanan Pengguna
- **Gaya Visual *Skeuomorphic Modern*:** Tampilan instrumen yang tegas, jelas dibaca dari jarak kerja, dan ringan (berbasis *Canvas* tanpa efek blur berat sehingga tetap lancar di HP lama).
- **Dua Tema Tampilan:** **Daylight Silver** (terang untuk siang hari/ruang terang) dan **Darkroom Carbon** (gelap untuk ruang redup/kedai malam).
- **Dwibahasa (i18n/L10n):** Bahasa Indonesia & Bahasa Inggris yang sinkron antara antarmuka aplikasi, *Text-to-Speech*, dan instruksi agen AI.
- **Umpan Balik Multi-Indra:** Kombinasi *smart beep engine* dan getaran *haptic* untuk konfirmasi tiap interaksi.

---

## 4. Gambaran Arsitektur (Versi Ramah Pelanggan)

```mermaid
flowchart LR
    HW["Timbangan Pintar ESP32\n(Scale-SamHL32D)\nHX711 80 SPS + DS18B20 + Tombol Fisik"] <-->|"Bluetooth SPP / BLE\n20 Hz + XOR Checksum"| APP["Aplikasi Android ScaleMind\n8 Modul: 4 Workspace + Vision On-Device"]
    APP <-->|"Mode 1: 0 Token"| OFFLINE["AI Offline Lokal\n(< 150 ms)"]
    APP <-->|"Mode 2: Multi-Provider"| REST["OpenAI-Compat AI\n(Groq, Gemini, dll.)"]
    APP <-->|"Mode 3: Real-Time Voice"| LIVE["Gemini Live\n(Audio Dua Arah)"]
```

**Mengapa pemisahan ini menguntungkan pelanggan?**
- **Lebih akurat & andal:** Chip ESP32 hanya fokus membaca berat, suhu, dan tombol fisik secara stabil tanpa terganggu beban AI.
- **Lebih hemat biaya & mudah di-upgrade:** Kecerdasan AI, tampilan, kasir, dan kamera berjalan di HP Android yang sudah dimiliki pelanggan, sehingga pembaruan fitur cukup lewat update aplikasi tanpa perlu mengganti unit timbangan.
- **Kompatibel mundur:** Pembaruan firmware v1.1 → v1.2 → v1.3 bersifat *software-only* dan tetap kompatibel dengan protokol v1.0.

---

## 5. Keamanan, Privasi & Keandalan

| Aspek | Perlindungan yang Diterapkan |
| :--- | :--- |
| **Proteksi Kalibrasi & Perangkat** | Perintah kritis (`CAL_ZERO`, `CAL`, `CAL_TEMP`, `FACTORY_RESET`, `OTA_BEGIN`, `OTA_CONFIRM`, `SET_LOADCELL`, `set_filter`, `nvs_status`, `wipe_nvs`, `flash`) **diblokir secara statis** dari AI/MCP. Kalibrasi hanya dapat dilakukan oleh manusia melalui *Manual Calibration Wizard*. |
| **Konfirmasi Aksi Sensitif** | Operasi penghapusan data (`note_delete`, `price_delete`, `memory_delete`, `container_delete`) wajib disetujui dengan menekan tombol **Konfirmasi** fisik di layar. |
| **Keamanan Kredensial** | Seluruh API key disimpan terenkripsi per penyedia menggunakan **Android Keystore (`EncryptedSharedPreferences`)** dan tidak pernah ditanam di kode sumber. |
| **Privasi Data Lokal** | Seluruh data transaksi, catatan, memori, wadah, dan resep tersimpan lokal di perangkat (`Room SQLite`) dengan `android:allowBackup="false"`. |
| **Keamanan Komunikasi** | Frame data timbangan 20 Hz diverifikasi dengan **XOR checksum**; trafik jaringan aplikasi memakai enkripsi (`cleartextTrafficPermitted="false"` default, disarankan `wss://`/`https://`). |
| **Keandalan Pembaruan Firmware** | Mekanisme **OTA rollback otomatis** — jika pembaruan firmware tidak terkonfirmasi dalam 10 detik setelah *reboot*, perangkat kembali ke partisi sebelumnya yang sehat. |

---

## 6. Lampiran: Ringkasan Spesifikasi Teknis

### Hardware & Firmware (`Scale-SamHL32D`)
| Spesifikasi | Detail |
| :--- | :--- |
| Mikrokontroler | ESP32 WROOM Classic (Dual-Core AMP, ESP-IDF v5.x) |
| Sensor Berat | HX711 (80 SPS + DSP filtering, konfigurasi profil loadcell di NVS `cal_v3`) |
| Sensor Suhu (Opsional) | DS18B20 via RMT 1-Wire (GPIO 16) |
| Tombol Fisik | GPIO 27 (Active-LOW, eksternal pull-up): Short = PTT, Double = Tare, Long = Re-discover BT |
| Indikator LED | GPIO 2 (Bluetooth Status), GPIO 15 (Status Probe Suhu) |
| Konektivitas | Bluetooth Classic SPP (utama) & BLE GATT Custom Service (alternatif) |
| Frekuensi Data | 20 Hz (dapat diatur ke 5 / 10 / 20 Hz), format JSON + XOR Checksum |
| Partisi & Update | Dual-OTA 4MB dengan *automatic rollback* |

### Aplikasi Android (`ScaleMind v1.0.0`)
| Spesifikasi | Detail |
| :--- | :--- |
| Pengembang & Paket | Samsara HomeLab · `com.samsarahomelab.scalemind` |
| Kompatibilitas OS | **Android 6.0 (API 23) hingga Android 15 (API 35)** *(mendukung HP Android lama)* |
| Arsitektur Modul | 8 Modul Gradle: `:app`, `:core:scale-link`, `:core:ui`, `:core:ai`, `:core:vision`, `:core:data`, `:feature:assistant`, `:feature:cockpit` |
| Basis Data Lokal | Room SQLite (pesan agen, log pengukuran, skill preset, memori, catatan, pola, harga, profil wadah, contoh *training* offline, sesi resep) |
| TLS & Jaringan | OkHttp 4.12.0 + Conscrypt TLS 1.3 (kompatibel Android 6–8) |
| Bahasa & Tema | Bahasa Indonesia & English · *Daylight Silver* & *Darkroom Carbon* |

---

## 7. FAQ Pelanggan (Pertanyaan yang Sering Diajukan)

**1. Apakah ScaleMind harus selalu terhubung ke internet?**
Tidak. Mode **Offline Deterministik** memungkinkan Anda menimbang, melakukan *tare*, menghitung harga, menyimpan catatan, dan memberi perintah suara dasar **100% tanpa internet**. Internet hanya diperlukan bila Anda ingin memakai AI *cloud* seperti Groq, OpenRouter, atau Gemini Live.

**2. Apakah biaya langganan AI-nya mahal?**
Tidak harus. Anda dapat menggunakan **Mode Offline (gratis, 0 token)** atau menghubungkan **tier gratis** dari penyedia seperti Groq, OpenRouter Free, Gemini REST, Cerebras, maupun Mistral AI. Aplikasi juga menyediakan penghitung token dan mode hemat token (`CORE`).

**3. Apakah AI bisa salah perintah lalu merusak kalibrasi timbangan saya?**
Tidak bisa. Sistem memiliki **daftar blokir statis (*static deny-list*)** yang mencegah AI menjalankan perintah kalibrasi, mengubah profil loadcell, melakukan *factory reset*, atau memperbarui firmware. Hal-hal tersebut hanya bisa dilakukan secara manual oleh manusia.

**4. Apakah bisa digunakan di HP Android lama?**
Bisa. ScaleMind mendukung mulai dari **Android 6.0 (API 23) hingga Android 15 (API 35)** lengkap dengan dukungan TLS 1.3 modern dan antarmuka *Canvas* yang ringan tanpa ketergantungan efek blur berat.

**5. Bagaimana jika tangan saya basah atau kotor saat menimbang?**
Anda bisa mengoperasikan timbangan tanpa menyentuh layar HP: cukup gunakan **perintah suara**, atau tekan **tombol fisik GPIO 27** pada unit timbangan (*tekan sekali* untuk bicara ke asisten, *tekan dua kali* untuk *tare*/nol).

**6. Apakah data harga, resep, dan transaksi saya aman?**
Seluruh data operasional tersimpan secara **lokal di perangkat Anda** (`allowBackup="false"`), dan API key penyedia AI dienkripsi menggunakan **Android Keystore**.

---

*Referensi teknis internal:* [README.md](../README.md) · [ARCHITECTURE.md](ARCHITECTURE.md) · [PROTOCOL_CONTRACT.md](PROTOCOL_CONTRACT.md) · [VERSIONING.md](../VERSIONING.md)
