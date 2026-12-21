# ARCHITECTURE.md — ScaleMind AI

## Topologi Sistem
- **ESP32 WROOM Classic (`firmware/`)**: Tetap murni sebagai periferal metrologi deterministik (Core 1: HX711 80 SPS + DSP; Core 0: BT Classic SPP / BLE GATT 20 Hz + DS18B20 RMT + TWDT).
- **Android APK (`android/`, 7 Modul)**: Berperan penuh sebagai endpoint AI Agent interaktif bergaya XiaoZhi (mic, speaker/TTS, VAD/barge-in, Canvas OLED-style avatar, MCP Tool Server).

## Opsi C — Hybrid Pluggable AI Backends (`:core:ai`)
1. **`OfflineCommandBackend`**: Intent parser deterministik EN/ID (< 150 ms) + Android `TextToSpeech` lokal via `DynamicLocaleManager`. Berjalan 100% offline (0 token), mendukung penyimpanan balasan chat terakhir ke Catatan dan ekstraksi daftar harga ke Niaga, serta menjadi fallback otomatis saat `429`/timeout.
2. **`OpenAiCompatBackend`**: Klien REST/SSE OpenAI-compatible (`/v1/chat/completions`, `OkHttp 4.12.0` + Conscrypt TLS 1.3 untuk API 23–28, nol `libopus`/NDK) dengan multi-turn tool calling (maks 8 ronde), `max_tokens` standar 2048 (768 pada mode hemat), history window 16 giliran, `usage` token meter, `GroqWhisperSttClient` opsional, serta streaming Gemini Neural TTS.
3. **`GeminiLiveBackend`**: Klien WebSocket `v1beta` `BidiGenerateContent` (raw PCM 16 kHz LE in / 24 kHz LE out, `NON_BLOCKING` function calling dengan seluruh tool aman tersedia saat handshake, audio transcription, ephemeral token / BYOK terenkripsi, preset model `gemini-4-live`, `gemini-3.8-live`, `gemini-3.1-flash-live-preview`).

## Optimasi Token & Keamanan Tool
- **`ToolScopeFilter`**: Default **`ALL`** (seluruh tool aman aktif bebas untuk keleluasaan penuh), dengan opsi **`CONTEXTUAL`** (memperluas konteks lintas tab & percakapan) atau **`CORE`** (8 tool inti) untuk penghematan token ekstrem, plus normalisasi skema JSON rekursif (termasuk array `items`).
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
- **`READ`**: `scale_get_status`, `scale_ping`, `scale_get_device_health`, `barista_get_brew_metrics`, `culinary_scale_bakers_formula`, `maker_calc_resin_ratio`, `maker_get_thermal_risk`, `industrial_estimate_pieces`, `measurement_get_recent`, `note_get`, `note_list`, `note_search`, `price_lookup`, `price_calculate_live`, `commerce_cart_list`, `container_list`, `container_match`, `memory_list`, `pattern_get_summary`, `recipe_get_progress`.
- **`SAFE_WRITE`**: `scale_tare`, `scale_set_unit`, `scale_hold_toggle`, `scale_timer_control`, `scale_set_stream_rate`, `measurement_log_save`, `note_save`, `note_append`, `note_update`, `price_save`, `price_save_batch`, `commerce_select_item`, `commerce_cart_add`, `commerce_cart_checkout`, `commerce_cart_clear`, `container_save_current`, `memory_save`, `recipe_start_from_note`, `recipe_control`, `offline_ai_feedback`, `app_navigate`.
- **`CONFIRM_REQUIRED`** (wajib tekan tombol fisik *Konfirmasi* di UI): `note_delete`, `price_delete`, `memory_delete`, `container_delete`.
