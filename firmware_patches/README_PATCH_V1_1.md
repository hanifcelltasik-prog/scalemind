# Patch Opsional Firmware `v1.1.0` (Software-Only — 0 Perubahan Hardware)

Patch ini **tidak mengubah** pinout (`GPIO 26/25/16/2/15`), HX711 80 SPS Core 1, DS18B20 RMT, Dual-Core AMP, maupun tabel partisi OTA 4MB. Seluruh perintah baru bersifat *backward-compatible* dengan protokol `v1.0.0`.

## Fitur Tambahan di `v1_1_software_only.patch`
1. **`PING`**:
   - Perintah: `{"cmd":"PING"}\r\n`
   - Respons: `{"ack":"PING","ok":true,"uptime_s":123,"rate_hz":20,"heap_free":123456,"ts":123456,"cs":"XX"}\r\n`
2. **`STREAM_RATE`**:
   - Perintah: `{"cmd":"STREAM_RATE","hz":5|10|20}\r\n`
   - Mengatur interval pengiriman frame di Core 0 (200 ms / 100 ms / 50 ms) untuk efisiensi daya/bandwidth saat timbangan siaga. Otomatis kembali ke `20 Hz` saat BT terputus.
3. **`LED_PULSE`** (memakai LED eksisting **GPIO 2** BT & **GPIO 15** DS18B20):
   - Perintah: `{"cmd":"LED_PULSE","target":"BT"|"TEMP","mode":"IDLE"|"LISTEN"|"THINK"|"ALERT"}\r\n`
   - Pola kedip software sinkron dengan status AI Agent (`ALERT` 100 ms, `LISTEN` 250 ms, `THINK` 500 ms). Flag atomik `led_temp_override` mencegah task DS18B20 menimpa pola `ALERT`, dan otomatis reset ke `IDLE` saat BT terputus.
4. **Ekstensi `SYS_INFO`**:
   - Menambahkan field diagnostik `"temp_ok"`, `"rate_hz"`, `"heap_free"`, dan `FW_VERSION = "1.1.0"`.

## Cara Menerapkan (Saat Ingin Flash ke ESP32)
```powershell
cd <root-repo-scalemind>
git apply firmware_patches\v1_1_software_only.patch
cd firmware
idf.py build flash monitor
```

## Cara Membatalkan Patch (Kembali ke Verbatim `v1.0.0`)
```powershell
cd <root-repo-scalemind>
git apply -R firmware_patches\v1_1_software_only.patch
```
