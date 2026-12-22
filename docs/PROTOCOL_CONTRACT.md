# Kontrak Protokol Komunikasi ESP32 <-> Android (v1.0)

## 1. Spesifikasi Transport
- **Mode Utama**: Bluetooth Classic SPP (UUID: `00001101-0000-1000-8000-00805F9B34FB`) dengan fallback `createInsecureRfcommSocketToServiceRecord` untuk Android 6–8.
- **Mode Alternatif**: BLE GATT Custom Service (`4FAFC201-1FB5-459E-8FCC-C5C9C331914B`), TX Notify (`BEB5483E-36E1-4688-B7F5-EA07361B26A8`), RX Write (`BEB5483E-36E1-4688-B7F5-EA07361B26A9`).
- **BLE MTU & Stream Reassembly**: Paket telemetri (~55–70 byte) melebihi payload default BLE ATT MTU (20 byte). Klien Android wajib memanggil `requestMtu(128)` (minimum >= 64 byte) **dan** melakukan *line-buffering* hingga karakter delimiter `\r\n` untuk menggabungkan notifikasi BLE yang terfragmentasi.
- **Frekuensi Streaming**: 20 Hz (interval 50 ms per frame).
- **Delimiter**: `\r\n` (CRLF).

## 2. Format Paket Telemetri (ESP32 -> Android)
```json
{"w":125.42,"t":92.5,"st":1,"ts":171052300,"cs":"58"}
```
| Field | Tipe | Keterangan |
| :--- | :--- | :--- |
| `w` | Float | Berat terkompensasi (gram), 2 desimal (dapat bernilai negatif pasca-`TARE`). |
| `t` | Float / `null` | Suhu DS18B20 terkalibrasi (°C), 1 desimal. `null` jika probe tidak terdeteksi. |
| `st` | Integer (`0`/`1`) | Stability flag: `1` = stabil (variance < ambang batas), `0` = dinamis. |
| `ts` | Long | Timestamp milidetik sejak boot (`esp_timer_get_time() / 1000`). |
| `cs` | String (2 hex) | XOR checksum 2-digit huruf kapital hex dari seluruh byte UTF-8 sebelum `,"cs"`. |

## 3. Format Paket Perintah (Android -> ESP32)
Setiap perintah diakhiri `\r\n`:
1. **Tare / Zero Operasional**: `{"cmd":"TARE"}\r\n` (Menolkan bacaan aktif via runtime offset tanpa merusak kalibrasi NVS; tombol UI `ZERO` memetakan ke perintah `TARE`; `HOLD` dan `UNIT` lokal di Android).
2. **Kalibrasi Titik Nol (Empty Pan)**: `{"cmd":"CAL_ZERO"}\r\n` (Meratakan 32 sampel stabil piringan kosong dan menyimpan `zero_offset` ke NVS).
3. **Kalibrasi Span 2-Titik**: `{"cmd":"CAL","val":500.00}\r\n` (Meratakan 32 sampel stabil dengan anak timbang 500.00g, menghitung `scale_factor`, dan menyimpan ke NVS).
4. **Kalibrasi Offset Probe Suhu DS18B20**: `{"cmd":"CAL_TEMP","val":25.00}\r\n` (Menghitung `temp_offset_c = val - t_raw` dan menyimpan ke NVS).
5. **Reset Kalibrasi Pabrik**: `{"cmd":"FACTORY_RESET"}\r\n`
6. **Info Firmware & Kalibrasi**: `{"cmd":"SYS_INFO"}\r\n`
7. **Inisiasi OTA**: `{"cmd":"OTA_BEGIN","size":1048576,"crc32":"1A2B3C4D"}\r\n`
8. **Konfirmasi Handshake Pasca-OTA**: `{"cmd":"OTA_CONFIRM"}\r\n` (wajib dikirim dalam 10 detik setelah reboot agar firmware tidak melakukan *automatic rollback*).

## 4. Format Paket Respons / ACK (ESP32 -> Android)
Setiap perintah menghasilkan satu baris respons JSON dengan field `ack` dan checksum XOR `cs` (diakhiri `\r\n`) **setelah** Core 1 menyelesaikan operasi NVS/metrologi:
- **ACK Sukses Umum**: `{"ack":"TARE","ok":true,"ts":171052350,"cs":"XX"}\r\n`
- **ACK Kalibrasi Nol**: `{"ack":"CAL_ZERO","ok":true,"zero":12345,"ts":171052380,"cs":"XX"}\r\n`
- **ACK Kalibrasi Span**: `{"ack":"CAL","ok":true,"scale":421.35,"ts":171052400,"cs":"XX"}\r\n`
- **ACK Kalibrasi Suhu**: `{"ack":"CAL_TEMP","ok":true,"t_off":-0.40,"ts":171052420,"cs":"XX"}\r\n`
- **Respons `SYS_INFO`**: `{"ack":"SYS_INFO","ok":true,"fw":"1.0.0","cal":true,"scale":421.35,"t_off":0.00,"part":"ota_0","ts":171052450,"cs":"XX"}\r\n`
- **Respons Error**: `{"ack":"CAL","ok":false,"err":"UNSTABLE_LOAD","ts":171052410,"cs":"XX"}\r\n`

Parser `:core:bluetooth` membedakan paket telemetri (`"w"` ada) dan paket respons (`"ack"` ada) **hanya setelah** memvalidasi checksum XOR `cs`.

---

## 5. Ekstensi v1.1 (Software-Only, Backward-Compatible — Aktif)
Sudah diterapkan di `firmware/` (`firmware_patches/v1_1_software_only.patch`) dan didukung penuh oleh `:core:scale-link` + `:app` (0 perubahan hardware):
- `{"cmd":"PING"}\r\n` → `{"ack":"PING","ok":true,"uptime_s":...,"rate_hz":...,"heap_free":...,"ts":...,"cs":"XX"}\r\n`
- `{"cmd":"STREAM_RATE","hz":5|10|20}\r\n` → `{"ack":"STREAM_RATE","ok":true,"ts":...,"cs":"XX"}\r\n`
- `{"cmd":"LED_PULSE","target":"BT"|"TEMP","mode":"IDLE"|"LISTEN"|"THINK"|"ALERT"}\r\n` → `{"ack":"LED_PULSE","ok":true,"ts":...,"cs":"XX"}\r\n`
- `SYS_INFO` diperluas dengan field `"temp_ok"`, `"rate_hz"`, `"heap_free"` (`fw: "1.1.0"`).

---

## 6. Ekstensi v1.2 (Akurasi DSP, NVS v3, & Konfigurasi Loadcell — Aktif)
Perubahan *software-only*, 100% *backward-compatible* dengan paket telemetri v1.0 & v1.1 (`TX_FRAME_BUF_SIZE = 512`, `RX_LINE_BUF_SIZE = 256`, `fw: "1.2.0"`):
- **NVS Key `cal_v3`** dengan migrasi otomatis *read-only* dari `cal_v2` (default `thermal_drift_coeff = 0.0` agar tidak ada drift termal palsu `-0.16g`).
- `{"cmd":"CAL_STATUS"}\r\n` → ACK detail lengkap NVS, kalibrasi, profil loadcell, `sps`, `rms_g`, `p2p`, `ovl`, `sat`.
- `{"cmd":"SET_LOADCELL","type":0..5,"cap_g":5000,"preset":1,"flt":0..2,"res_g":0.01,"azt_g":0.08,"dz_g":0.05,"k_temp":0.0,"ovl_pct":105,"mv_v":2.0}\r\n` → menyimpan profil kapasitas/tipe loadcell ke NVS `cal_v3` dan langsung menerapkannya ke Core 1 DSP.
- `SYS_INFO` diperluas dengan `"zero"`, `"nvs"`, `"cap_g"`, `"lc_type"`, `"flt"`, `"sps"`, `"rms_g"`, `"ovl"`, `"sat"`, `"scale"` (4 desimal).
- Seluruh perintah konfigurasi loadcell & kalibrasi tetap **diblokir** dari AI/MCP (`ScaleToolRegistry`).

---

## 7. Ekstensi v1.3 (Scale-SamHL32D, Tombol GPIO 27, & Hardening — Aktif)
- **Nama Bluetooth**: `DEVICE_NAME = "Scale-SamHL32D"` (SPP server: `ScaleSamHL32DSPP`, UUID BLE asli dipertahankan).
- **Tombol Interaksi Fisik**: `GPIO 27` (`PIN_BTN_INTERACT`, Active-LOW ke GND, eksternal pull-up ke VCC → internal pull-up dimatikan).
  - **Short press (40–600 ms)**: `{"ack":"BTN","ok":true,"act":"SHORT","ts":...,"cs":"XX"}\r\n` → memicu **Voice PTT** di APK.
  - **Double press (≤ 350 ms)**: eksekusi **`TARE` lokal** langsung di Core 1 + `{"ack":"BTN","ok":true,"act":"DOUBLE","ts":...,"cs":"XX"}\r\n`.
  - **Long press (1.5–4.0 s)**: `{"ack":"BTN","ok":true,"act":"LONG","ts":...,"cs":"XX"}\r\n` + mengaktifkan ulang discoverable/advertising bila sedang terputus.
- **Flag Status Telemetri Opsional** (kompatibel mundur, hanya disertakan saat abnormal agar frame normal tetap ringkas):
  - `"hx":0` saat HX711 terputus / no signal
  - `"ovl":1` saat overload
  - `"sat":1` saat saturasi ADC 24-bit
- **ACK Diperluas**:
  - `STREAM_RATE` menyertakan `"rate_hz":5|10|20`.
  - `SYS_INFO` menyertakan `"name":"Scale-SamHL32D"` dan `"btn":true` (`fw: "1.3.0"`).
