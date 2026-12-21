# ScaleMind

> **Developer:** Samsara HomeLab · **Version:** `1.0.0` · **Package:** `com.samsarahomelab.scalemind`

Companion Android AI Voice Agent bergaya XiaoZhi untuk timbangan pintar **ESP32 WROOM Classic** (HX711 80 SPS + DS18B20 opsional via RMT).

Lihat [VERSIONING.md](VERSIONING.md) untuk kebijakan *version control*, *branching*, dan rilis, serta [CHANGELOG.md](CHANGELOG.md) untuk catatan perubahan. Aset logo resmi tersimpan di [`docs/brand/`](docs/brand/).

## Arsitektur
- **Firmware (`firmware/`)**: ESP-IDF v5.x Dual-Core AMP (`v1.1.0` software-only patch sudah diterapkan: `PING`, `STREAM_RATE`, `LED_PULSE` GPIO 2/15, ekstensi `SYS_INFO`). Pinout hardware tetap: `HX711 DOUT=26`, `SCK=25`, `DS18B20=16`, `LED BT=2`, `LED Temp=15`.
- **Android (`android/`, 7 modul AI-First, `minSdk 23` – `targetSdk 35`)**:
  - `:core:scale-link` — Protokol BT Classic SPP / BLE GATT 20 Hz + XOR checksum + Simulator.
  - `:core:ui` — *Skeuomorphic Modern* Canvas-only (tanpa `RenderEffect`), EN/ID.
  - `:core:ai` — Opsi C Hybrid Pluggable (`OfflineCommandBackend`, `XiaozhiWebSocketBackend` + MCP JSON-RPC 2.0, `GeminiLiveBackend` PCM 16k/24k).
  - `:core:data` — Room DB (`agent_messages`, `measurement_logs`, `preset_skills`).
  - `:feature:assistant` — Layar agen interaktif + `AgentAvatarLcd` Canvas + konfirmasi tool.
  - `:feature:cockpit` — Readout bobot/suhu/flow rate `dm/dt`/timer + riwayat log.

## Keamanan
- **API Key & Token**: Tidak pernah di-hardcode di repo; disimpan di perangkat via `EncryptedSharedPreferences` (Android Keystore).
- **Kalibrasi & OTA**: Perintah `CAL_ZERO`, `CAL`, `CAL_TEMP`, `FACTORY_RESET`, `OTA_BEGIN`, dan `OTA_CONFIRM` **diblokir secara statis** dari AI/MCP dan hanya bisa dijalankan lewat tombol fisik di *Manual Calibration Wizard*.
- **Jaringan**: `cleartextTrafficPermitted="false"` secara default (`network_security_config.xml`); gunakan `wss://` untuk produksi.
- **Backup & Secret Hygiene**: `android:allowBackup="false"`, file signing (`*.jks`, `*.keystore`), `local.properties`, `.env*`, dan output build diabaikan lewat `.gitignore`.

## Verifikasi Cepat
```bash
python scripts/validate_telemetry.py
python scripts/verify_metrology_math.py
cd android
gradle :core:scale-link:testDebugUnitTest :core:ai:testDebugUnitTest :app:assembleDebug
```
