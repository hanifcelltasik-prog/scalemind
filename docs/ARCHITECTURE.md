# ARCHITECTURE.md — ScaleMind AI

## Topologi Sistem
- **ESP32 WROOM Classic (`firmware/`)**: Tetap murni sebagai periferal metrologi deterministik (Core 1: HX711 80 SPS + DSP; Core 0: BT Classic SPP / BLE GATT 20 Hz + DS18B20 RMT + TWDT).
- **Android APK (`android/`, 7 Modul)**: Berperan penuh sebagai endpoint AI Agent interaktif bergaya XiaoZhi (mic, speaker/TTS, VAD/barge-in, Canvas OLED-style avatar, MCP Tool Server).

## Opsi C — Hybrid Pluggable AI Backends (`:core:ai`)
1. **`OfflineCommandBackend`**: Intent parser deterministik EN/ID (< 150 ms) + Android `TextToSpeech` lokal via `DynamicLocaleManager`. Berjalan 100% offline.
2. **`XiaozhiWebSocketBackend`**: Klien WebSocket (`OkHttp 4.12.0` + Conscrypt TLS 1.3 untuk API 23–28) sesuai protokol `xiaozhi-esp32` (`hello`, `listen`, `stt`, `llm`+`emotion`, `tts`, `abort`, `mcp` JSON-RPC 2.0). Mendukung `OpusCodecBridge` (native `libopus` opsional saat CMake+source tersedia).
3. **`GeminiLiveBackend`**: Klien WebSocket `v1beta` `BidiGenerateContent` ke `gemini-4-live` (raw PCM 16 kHz LE in / 24 kHz LE out, `NON_BLOCKING` function calling, audio transcription, ephemeral token / BYOK terenkripsi).

## Peta Dependensi Modul
```text
:app
 ├── :feature:assistant ──> :core:ai, :core:ui
 ├── :feature:cockpit   ──> :core:ui, :core:data
 ├── :core:ai           ──> :core:ui (LocaleManager saja)
 ├── :core:data
 ├── :core:scale-link
 └── :core:ui
```
`:feature:*` tidak saling bergantung; seluruh integrasi tool sensor & database diikat oleh `:app` (`SmartScaleToolAdapters`).

## Batas Keamanan MCP / Tool Calling
- **`READ`**: `scale_get_status`, `scale_ping`, `scale_get_device_health`, `barista_get_brew_metrics`, `culinary_scale_bakers_formula`, `maker_calc_resin_ratio`, `maker_get_thermal_risk`, `industrial_estimate_pieces`, `measurement_get_recent`.
- **`SAFE_WRITE`**: `scale_tare`, `scale_set_unit`, `scale_hold_toggle`, `scale_timer_control`, `scale_set_stream_rate`.
- **`CONFIRM_REQUIRED`** (wajib tekan tombol fisik *Setuju* di UI): `measurement_log_save`.
- **STATIC DENY-LIST (Diblokir dari AI)**: `CAL_ZERO`, `CAL`, `CAL_TEMP`, `FACTORY_RESET`, `OTA_BEGIN`, `OTA_CONFIRM`.
