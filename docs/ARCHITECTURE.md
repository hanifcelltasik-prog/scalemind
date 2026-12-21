# ARCHITECTURE.md — ScaleMind AI

## Topologi Sistem
- **ESP32 WROOM Classic (`firmware/`)**: Tetap murni sebagai periferal metrologi deterministik (Core 1: HX711 80 SPS + DSP; Core 0: BT Classic SPP / BLE GATT 20 Hz + DS18B20 RMT + TWDT).
- **Android APK (`android/`, 7 Modul)**: Berperan penuh sebagai endpoint AI Agent interaktif bergaya XiaoZhi (mic, speaker/TTS, VAD/barge-in, Canvas OLED-style avatar, MCP Tool Server).

## Opsi C — Hybrid Pluggable AI Backends (`:core:ai`)
1. **`OfflineCommandBackend`**: Intent parser deterministik EN/ID (< 150 ms) + Android `TextToSpeech` lokal via `DynamicLocaleManager`. Berjalan 100% offline (0 token). Juga menjadi jalur cepat (*hybrid offline-first*) & fallback otomatis saat `429`/timeout.
2. **`OpenAiCompatBackend`**: Klien REST OpenAI-compatible (`/v1/chat/completions`, `OkHttp 4.12.0` + Conscrypt TLS 1.3 untuk API 23–28, nol `libopus`/NDK) dengan multi-turn tool calling (maks 3 ronde), `max_tokens` eksplisit, history window terbatas, `usage` token meter, serta `GroqWhisperSttClient` opsional. Mendukung preset: **Groq (Free)**, **OpenRouter Free**, **Gemini REST**, **Cerebras**, **Cloudflare AI**, **Meta Muse (`muse-ember-1.1`)**, **Ollama Local**, dan **Custom**.
3. **`GeminiLiveBackend`**: Klien WebSocket `v1beta` `BidiGenerateContent` (raw PCM 16 kHz LE in / 24 kHz LE out, `NON_BLOCKING` function calling, audio transcription, ephemeral token / BYOK terenkripsi, preset model `gemini-4-live`, `gemini-3.8-live`, `gemini-3.1-flash-live-preview`).

## Optimasi Token & Keamanan Tool
- **`ToolScopeFilter`**: Memangkas skema tool dari 34 tool menjadi `CORE` (8), `CONTEXTUAL` (5 tool inti + domain tab/keyword), atau `ALL` (34), plus normalisasi & pemadatan skema JSON.
- **`AgentAvatarLcd` & `AgentEmotion`**: Dipertahankan penuh dan aktif untuk semua backend tanpa tambahan panggilan LLM.
- **`ScaleToolRegistry` Static Deny-List (Diblokir dari AI)**: `CAL_ZERO`, `CAL`, `CAL_TEMP`, `FACTORY_RESET`, `OTA_BEGIN`, `OTA_CONFIRM`, `set_loadcell`, `set_filter`, `nvs_status`, `wipe_nvs`, `flash`.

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

## Batas Keamanan Tool Calling
- **`READ`**: `scale_get_status`, `scale_ping`, `scale_get_device_health`, `barista_get_brew_metrics`, `culinary_scale_bakers_formula`, `maker_calc_resin_ratio`, `maker_get_thermal_risk`, `industrial_estimate_pieces`, `measurement_get_recent`.
- **`SAFE_WRITE`**: `scale_tare`, `scale_set_unit`, `scale_hold_toggle`, `scale_timer_control`, `scale_set_stream_rate`.
- **`CONFIRM_REQUIRED`** (wajib tekan tombol fisik *Setuju* di UI): `measurement_log_save`.
