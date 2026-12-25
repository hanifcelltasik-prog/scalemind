# AGENTS.md — ScaleMind AI (Interactive Voice Agent + ESP32 Smart Scale)

## 1. Sumber Kebenaran (Source of Truth)
- `docs/PROTOCOL_CONTRACT.md` — Kontrak telemetri ESP32 20 Hz JSON + XOR checksum & perintah serial (diadopsi utuh dari `SmartScale`).
- `docs/ARCHITECTURE.md` — Arsitektur 7-modul Android AI-First (Opsi C: Hybrid Pluggable Offline / OpenAI-Compat Multi-AI / Gemini Live).

## 2. Invarian Keras (Strict Invariants)

### A. Firmware ESP32 (`firmware/`) — CLONE READ-ONLY HARDWARE
- **DILARANG** mengubah pinout hardware, konfigurasi DSP 80 SPS, RMT DS18B20, isolasi Dual-Core AMP, atau partisi OTA 4MB:
  - `HX711 DOUT / DT`: **GPIO 26**
  - `HX711 SCK / CLK`: **GPIO 25**
  - `DS18B20 DATA / DQ`: **GPIO 16** (RMT 1-Wire)
  - `LED Status BT`: **GPIO 2**
  - `LED Status DS18B20`: **GPIO 15**
  - `Tombol Interaksi Fisik`: **GPIO 27** (Active-LOW ke GND, eksternal pull-up ke VCC)
- Default `DEVICE_NAME = "Scale-SamHL32D"` (sebelumnya `"SmartScale-Pro"`) dengan UUID BLE asli tetap dipertahankan agar kompatibel dengan APK lama & baru.
- Setiap perubahan firmware di masa depan wajib **software-only** dan *backward-compatible*.

### B. Aplikasi Android (`android/`) — 7 Modul AI-First
- `minSdk = 24` (Android 7.0), `targetSdk = 35`, `compileSdk = 35`, `abiFilters = ["arm64-v8a"]`, `isCoreLibraryDesugaringEnabled = true`.
- Modul Gradle:
  - `:app` — Shell navigasi, BT manager, Calibration Wizard manual, Settings, wiring `SmartScaleToolAdapters`.
  - `:core:scale-link` — Protokol BT SPP/BLE 20 Hz + XOR CS validator + izin dual-tier API 23/31+ + simulator.
  - `:core:ui` — Design System **Skeuomorphic Modern** (`LocalSkeuoColors`, Canvas-only tanpa `RenderEffect` blur), `DynamicLocaleManager` (EN/ID).
  - `:core:ai` — Opsi C Hybrid Pluggable (`OfflineCommandBackend`, `OpenAiCompatBackend`, `GeminiLiveBackend`), `AudioPipelineManager`, `ScaleToolRegistry` + `ToolScopeFilter`, `AgentCredentialStore` (per-provider encrypted keys).
  - `:core:data` — Room SQLite ramping (`AgentMessageEntity`, `MeasurementLogEntity`, `PresetSkillEntity`).
  - `:feature:assistant` — UI avatar ekspresif (`AgentAvatarLcd` Canvas + `AgentEmotion`), transkrip, tombol PTT/VAD/Abort, konfirmasi tool.
  - `:feature:cockpit` — Readout bobot/suhu/flow rate `dm/dt`/timer + quick skill cards + riwayat pengukuran.
- **Keamanan Tool AI**: Perintah kalibrasi & destruktif (`CAL_ZERO`, `CAL`, `CAL_TEMP`, `FACTORY_RESET`, `OTA_BEGIN`, `OTA_CONFIRM`) **WAJIB DIBLOKIR** dari eksekusi AI/MCP.
- **Lokalisasi (i18n/L10n)**: `AppCompatDelegate.setApplicationLocales()` + `values` (EN) & `values-in` (ID) di setiap modul UI, sinkron dengan `TextToSpeech` dan `system_instruction` agen.

## 3. Verifikasi Wajib
- `python scripts/validate_telemetry.py`
- `python scripts/verify_metrology_math.py`
- Gradle unit tests (`:core:scale-link:testDebugUnitTest`, `:core:ai:testDebugUnitTest`) dan `:app:assembleDebug`.
