# ScaleMind AI Hybrid 2-Tier Vision Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Menambahkan subsistem **`:core:vision`** Hybrid 2-Tier (On-Device `LiteRT` INT8 + Cloud Multimodal Escalation) dengan **master toggle Total Disable** di Pengaturan (`isVisionEnabled`, default `false`), isolasi penuh bebas konflik, integrasi parameter konteks ke core engine (`AgentContextBuilder`, `ToolScopeFilter`, `OfflineCommandBackend`), dan ketangguhan *zero-crash / zero heavy residue*.

**Architecture:** Modul baru `:core:vision` (hanya bergantung pada `:core:ui`) menjalankan seluruh operasi CameraX, kompresi JPEG, trigger `EVENT_DRIVEN`/`ON_DEMAND`, manajemen model hybrid (bundled default + SAF import kustom), dan detektor LiteRT pada single-thread executor terisolasi. Saat `isVisionEnabled == false`, tidak ada binding kamera, alokasi interpreter, thread, cache frame, tool LLM, maupun token prompt vision yang aktif (*Total Disable*). Modul `:app` menjadi satu-satunya penghubung antara `:core:vision`, `:core:scale-link` (tidak diubah), `:core:ai`, dan UI.

**Tech Stack:** Kotlin `2.0.21`, AGP `8.7.3`, Jetpack Compose BOM `2024.12.01`, CameraX (`camera-core`, `camera-camera2`, `camera-lifecycle`, `camera-view`), LiteRT / TensorFlow Lite INT8 (`CPU + XNNPACK` default), JUnit `4.13.2`, Kotlinx Coroutines Test `1.9.0`.

**Spec:** [2026-12-22-vision-hybrid-design.md](../specs/2026-12-22-vision-hybrid-design.md)

## Global Constraints

- `minSdk = 23`, `targetSdk = 35`, `compileSdk = 35`, `jvmTarget = "17"`, `isCoreLibraryDesugaringEnabled = true`.
- Firmware `firmware/` **read-only** — nol perubahan pada hardware/pinout/DSP/BT 20 Hz.
- `:core:scale-link` **tidak diubah** — jalur telemetri 20 Hz tetap steril.
- `:feature:*` **tidak saling bergantung**; seluruh integrasi diikat di `:app`.
- Master switch `isVisionEnabled` default **`false` (Total Disable)**: nol kamera, nol LiteRT interpreter, nol executor berjalan, nol tool vision, nol prompt tokens tambahan.
- Static deny-list `ScaleToolRegistry` (`CAL_ZERO`, `CAL`, `CAL_TEMP`, `FACTORY_RESET`, `OTA_BEGIN`, `OTA_CONFIRM`, `set_loadcell`, `set_filter`, `nvs_status`, `wipe_nvs`, `flash`) **tidak berubah**.
- Rendering overlay Compose wajib **Canvas-only** (tanpa `RenderEffect` blur).
- Lokalisasi wajib sinkron: `values` (EN) dan `values-in` (ID) di setiap modul UI yang disentuh.
- Delegate default LiteRT wajib **`CPU + XNNPACK` (`numThreads = 2`)**; hindari NNAPI/GPU sebagai default di API 23–28.
- Seluruh proses teardown saat toggle OFF / lifecycle stop wajib deterministik: `unbindAll()` → `interpreter.close()` → `executor.shutdownNow()` → hapus buffer & snapshot cache.

## Review Focus

1. **Toggle OFF di tengah inferensi / capture aktif** — Ketika `isVisionEnabled` diubah dari `true` ke `false` saat kamera atau LiteRT sedang memproses frame, aplikasi tidak boleh crash (`IllegalStateException` / native use-after-close), tidak boleh menyisakan thread hidup, dan cache snapshot harus langsung dikosongkan. *(Diuji di Task 4 & Task 6)*
2. **Model kustom `.tflite` korup / shape tensor salah** — File acak, rank ≠ 4, channel ≠ 3, atau ukuran > 100 MB harus ditolak bersih dan otomatis rollback ke model default dengan status `MODEL_ERROR_FALLBACK`, tanpa crash. *(Diuji di Task 3 & Task 4)*
3. **`EVENT_DRIVEN` spam saat berat berosilasi dekat ambang stabil** — Perubahan kecil `< 5.0 g` atau event berulang `< 1800 ms` tidak boleh memicu *auto-capture* berturut-turut; mode `ON_DEMAND` harus mengabaikan 100% frame otomatis dan event timbangan. *(Diuji di Task 2)*
4. **Provider AI non-vision / base64 bocor ke history** — Ketika `OpenAiCompatBackend` memakai provider tanpa dukungan vision atau saat beberapa giliran berlalu, string `data:image/jpeg;base64,...` tidak boleh tersimpan di history 16 giliran dan harus degradasi mulus ke konteks teks. *(Diuji di Task 5)*
5. **Tool & prompt vision bocor saat `isVisionEnabled == false`** — `ToolScopeFilter` harus menyembunyikan `vision_get_latest_detections` dan `vision_capture_snapshot` di semua mode (`ALL`, `CONTEXTUAL`, `CORE`) saat vision nonaktif, dan `AgentContextBuilder.buildPromptBlock()` tidak boleh menambahkan header `[VISION]` saat `activeVisionSummary == null`. *(Diuji di Task 5)*

---

### File Structure

**Dibuat baru:**
- `android/core/vision/build.gradle.kts` — Konfigurasi library Gradle `:core:vision` (`minSdk = 23`, CameraX, LiteRT, JUnit/Coroutines Test).
- `android/core/vision/src/main/AndroidManifest.xml` — Deklarasi opsional fitur kamera (`required="false"`).
- `android/core/vision/src/main/res/values/strings.xml` & `values-in/strings.xml` — String EN/ID status vision & error validasi.
- `android/core/vision/src/main/java/com/scalemind/core/vision/contract/VisionModels.kt` — Kontrak data murni (`VisionConfig`, `VisionTriggerMode`, `VisionBackendStatus`, `DetectedObject`, `VisionDetectionSnapshot`, `VisionModelSpec`, `OutputTensorFormat`, `ImageSnapshot`).
- `android/core/vision/src/main/java/com/scalemind/core/vision/trigger/VisionTriggerController.kt` — State machine `DISABLED` / `EVENT_DRIVEN` / `ON_DEMAND`, gate stabilitas, delta berat, cooldown.
- `android/core/vision/src/main/java/com/scalemind/core/vision/detector/LabelMapParser.kt` — Parser `labels.txt` toleran.
- `android/core/vision/src/main/java/com/scalemind/core/vision/detector/YoloOutputParser.kt` — Parsing `[1, 4+C, N]`, `[1, N, 4+C]`, `SSD_DETECTION_PACK`, dekuantisasi INT8/UINT8, dan NMS.
- `android/core/vision/src/main/java/com/scalemind/core/vision/model/ModelTensorValidator.kt` — Validator tensor input/output & batas ukuran file.
- `android/core/vision/src/main/java/com/scalemind/core/vision/model/VisionModelManager.kt` — Default bundled model + SAF import lokal + atomic rollback.
- `android/core/vision/src/main/java/com/scalemind/core/vision/detector/LiteRtObjectDetector.kt` — Wrapper interpreter thread-safe + reusable buffer + `CPU + XNNPACK` + graceful `close()`.
- `android/core/vision/src/main/java/com/scalemind/core/vision/camera/FrameCompressor.kt` — Resize proporsional (`512`/`640`/`768`), ROI crop dengan padding clamped, JPEG encode defensif `OutOfMemoryError`.
- `android/core/vision/src/main/java/com/scalemind/core/vision/camera/CameraCaptureEngine.kt` — Wrapper CameraX lifecycle-bound (`STRATEGY_KEEP_ONLY_LATEST`, `640×480`).
- `android/core/vision/src/main/java/com/scalemind/core/vision/VisionRuntimeCoordinator.kt` — Orkestrator tunggal dengan **Total Disable teardown**, isolasi executor, dan `StateFlow` konteks vision.
- `android/core/vision/src/main/assets/models/` — Slot model mini INT8 default (`default_detector_int8.tflite` + `default_labels.txt`).
- `android/core/ui/src/main/java/com/scalemind/core/ui/vision/VisionBoundingBoxOverlay.kt` — Overlay bounding box Compose `Canvas`-only.
- Unit tests di `android/core/vision/src/test/java/com/scalemind/core/vision/...`.

**Dimodifikasi:**
- `android/settings.gradle.kts` — Tambah `include(":core:vision")`.
- `android/gradle/libs.versions.toml` — Tambah CameraX & LiteRT dependencies.
- `android/app/src/main/AndroidManifest.xml` — Tambah `android.permission.CAMERA` & `<uses-feature android.hardware.camera.any android:required="false" />`.
- `android/core/ai/src/main/java/com/scalemind/core/ai/contract/AgentContract.kt` — Tambah `ImageAttachment` & field opsional `attachments` pada pesan user.
- `android/core/ai/src/main/java/com/scalemind/core/ai/memory/AgentContextBuilder.kt` — Tambah parameter opsional `activeVisionSummary: String? = null` (nol token saat `null`).
- `android/core/ai/src/main/java/com/scalemind/core/ai/mcp/ToolScopeFilter.kt` — Tambah `VISION_TOOLS` & flag `visionEnabled: Boolean = false` (total hide saat `false`).
- `android/core/ai/src/main/java/com/scalemind/core/ai/mcp/ScaleToolRegistry.kt` — Daftarkan 2 tool `READ`: `vision_get_latest_detections`, `vision_capture_snapshot`.
- `android/core/ai/src/main/java/com/scalemind/core/ai/backend/OfflineCommandBackend.kt` — Intent lokal cepat (*"ada berapa benda?"*, *"lihat apa?"*).
- `android/core/ai/src/main/java/com/scalemind/core/ai/backend/OpenAiCompatBackend.kt` — Serialisasi multimodal opsional + degradasi non-vision + strip base64 dari history.
- `android/core/ai/src/main/java/com/scalemind/core/ai/backend/GeminiLiveBackend.kt` — Kirim JPEG `realtimeInput` on-snapshot.
- `android/feature/assistant/src/main/java/com/scalemind/feature/assistant/AssistantScreen.kt` — Slot mini preview kamera & tombol *Scan / Tanya Kamera* (hanya dirender saat `isVisionEnabled == true`).
- `android/app/src/main/java/com/scalemind/ai/...` — Settings section **Vision** (Master Toggle default OFF, Mode Pemicu, Sensitivitas Event, Resolusi Snapshot, Import/Reset Model Kustom), permission launcher *just-in-time*, dan wiring `VisionRuntimeCoordinator` ↔ `ScaleProactiveEngine` ↔ `SmartScaleToolAdapters`.

---

### Task 1: Scaffolding Modul `:core:vision` & Kontrak Data

**Files:**
- Modify: `android/settings.gradle.kts`
- Modify: `android/gradle/libs.versions.toml`
- Create: `android/core/vision/build.gradle.kts`
- Create: `android/core/vision/src/main/AndroidManifest.xml`
- Create: `android/core/vision/src/main/res/values/strings.xml`
- Create: `android/core/vision/src/main/res/values-in/strings.xml`
- Create: `android/core/vision/src/main/java/com/scalemind/core/vision/contract/VisionModels.kt`
- Test: `android/core/vision/src/test/java/com/scalemind/core/vision/VisionModelsTest.kt`

**Interfaces:**
- Produces: `VisionConfig`, `VisionTriggerMode`, `TriggerReason`, `VisionBackendStatus`, `NormalizedBox`, `DetectedObject`, `VisionDetectionSnapshot`, `VisionModelSpec`, `OutputTensorFormat`, `ImageSnapshot` serta helper `VisionDetectionSnapshot.toCompactContextSummary(ageMs: Long): String`.

- [ ] **Step 1: Tulis unit test gagal `VisionModelsTest`** untuk `NormalizedBox.areaRatio` (termasuk box terbalik/di luar batas), default `VisionConfig(enabled = false, mode = EVENT_DRIVEN, minFrameIntervalMs = 333L, stableWeightDeltaGrams = 5.0f, eventCooldownMs = 1800L, minConfidence = 0.45f, maxDetections = 10, maxSnapshotDimensionPx = 640, jpegQuality = 75)`, dan `toCompactContextSummary()`.
- [ ] **Step 2: Jalankan test untuk memastikan gagal** — `.\android\gradlew.bat -p android :core:vision:testDebugUnitTest` (belum terdaftar).
- [ ] **Step 3: Daftarkan `:core:vision` di `settings.gradle.kts`, tambah CameraX & LiteRT ke `libs.versions.toml`, buat `build.gradle.kts`, `AndroidManifest.xml`, `strings.xml` (EN/ID), dan `VisionModels.kt`.**
- [ ] **Step 4: Jalankan test hingga lulus** — `.\android\gradlew.bat -p android :core:vision:testDebugUnitTest`.
- [ ] **Step 5: Commit** perubahan scaffolding & kontrak `:core:vision`.

---

### Task 2: `VisionTriggerController` (Total Disable, Event-Driven, On-Demand)

**Files:**
- Create: `android/core/vision/src/main/java/com/scalemind/core/vision/trigger/VisionTriggerController.kt`
- Test: `android/core/vision/src/test/java/com/scalemind/core/vision/VisionTriggerControllerTest.kt`

**Interfaces:**
- Consumes: `VisionConfig`, `VisionTriggerMode`, `TriggerReason` dari Task 1.
- Produces:
  - `fun updateConfig(config: VisionConfig)`
  - `fun onScaleReading(weightGrams: Float, isStable: Boolean, nowMs: Long): TriggerReason?`
  - `fun evaluateFrameGate(nowMs: Long): TriggerReason?`
  - `fun requestManualCapture(): Unit`
  - `fun requestToolCapture(): Unit`
  - `fun reset(): Unit`

- [ ] **Step 1: Tulis unit test gagal `VisionTriggerControllerTest`** mencakup:
  - Saat `enabled = false`, `onScaleReading()`, `evaluateFrameGate()`, dan `requestManualCapture()` selalu mengembalikan `null` (Total Disable).
  - Saat `EVENT_DRIVEN`, `evaluateFrameGate()` menolak frame jika selang `< 333L` ms dan menerima pada `>= 333L` ms.
  - Saat `EVENT_DRIVEN`, `onScaleReading()` menolak jika `!isStable`, menolak delta `< 5.0f`, menolak dalam cooldown `< 1800L` ms, dan memicu `SCALE_STABLE_CHANGE` saat semua terpenuhi.
  - Saat `ON_DEMAND`, frame periodik dan event berat selalu `null`; hanya `requestManualCapture()` → `MANUAL_CAPTURE` dan `requestToolCapture()` → `AI_TOOL_REQUEST` yang lolos satu kali lalu kembali `null`.
  - `reset()` membersihkan state pending capture, timestamp terakhir, dan berat terakhir.
- [ ] **Step 2: Jalankan test untuk memastikan gagal.**
- [ ] **Step 3: Implementasikan `VisionTriggerController` murni Kotlin (thread-safe dengan `@Synchronized`).**
- [ ] **Step 4: Jalankan test hingga lulus.**
- [ ] **Step 5: Commit.**

---

### Task 3: Parser Label, Output YOLO/SSD, NMS & Validator Tensor

**Files:**
- Create: `android/core/vision/src/main/java/com/scalemind/core/vision/detector/LabelMapParser.kt`
- Create: `android/core/vision/src/main/java/com/scalemind/core/vision/detector/YoloOutputParser.kt`
- Create: `android/core/vision/src/main/java/com/scalemind/core/vision/model/ModelTensorValidator.kt`
- Test: `android/core/vision/src/test/java/com/scalemind/core/vision/LabelMapParserTest.kt`
- Test: `android/core/vision/src/test/java/com/scalemind/core/vision/YoloOutputParserTest.kt`
- Test: `android/core/vision/src/test/java/com/scalemind/core/vision/ModelTensorValidatorTest.kt`

**Interfaces:**
- Produces:
  - `LabelMapParser.parse(rawText: String): List<String>` & `labelFor(labels: List<String>, classId: Int): String`
  - `YoloOutputParser.parseYoloRaw(...)`, `parseSsdPack(...)`, `dequantize(value: Int, scale: Float, zeroPoint: Int): Float`, `applyNms(candidates: List<DetectedObject>, iouThreshold: Float = 0.45f, maxDetections: Int = 10): List<DetectedObject>`
  - `ModelTensorValidator.validateFileSize(bytes: Long): ValidationResult`, `validateInputShape(shape: IntArray, dtype: TensorDType): ValidationResult`, `detectOutputFormat(outputShapes: List<IntArray>): OutputTensorFormat?`

- [ ] **Step 1: Tulis unit test gagal** untuk:
  - `LabelMapParserTest` (kosong, komentar `#`, whitespace, fallback `"class_<id>"`).
  - `YoloOutputParserTest` (tata letak `[1, 4+C, N]` dan `[1, N, 4+C]`, `SSD_DETECTION_PACK`, dekuantisasi INT8/UINT8, filter `minConfidence = 0.45f`, NMS IoU `0.45f`, pemangkasan `maxDetections = 10`).
  - `ModelTensorValidatorTest` (shape valid `[1, 320, 320, 3]`, invalid rank ≠ 4, channel ≠ 3, dimensi `< 160` atau `> 640`, ukuran file `> 100 MB` ditolak, `> 50 MB` warning).
- [ ] **Step 2: Jalankan test untuk memastikan gagal.**
- [ ] **Step 3: Implementasikan `LabelMapParser`, `YoloOutputParser`, dan `ModelTensorValidator` murni JVM.**
- [ ] **Step 4: Jalankan test hingga lulus.**
- [ ] **Step 5: Commit.**

---

### Task 4: `FrameCompressor`, `VisionModelManager`, `LiteRtObjectDetector`, `CameraCaptureEngine` & `VisionRuntimeCoordinator`

**Files:**
- Create: `android/core/vision/src/main/java/com/scalemind/core/vision/camera/FrameCompressor.kt`
- Create: `android/core/vision/src/main/java/com/scalemind/core/vision/model/VisionModelManager.kt`
- Create: `android/core/vision/src/main/java/com/scalemind/core/vision/detector/LiteRtObjectDetector.kt`
- Create: `android/core/vision/src/main/java/com/scalemind/core/vision/camera/CameraCaptureEngine.kt`
- Create: `android/core/vision/src/main/java/com/scalemind/core/vision/VisionRuntimeCoordinator.kt`
- Create: `android/core/vision/src/main/assets/models/default_labels.txt` (+ placeholder dokumentasi/aset model INT8 default ≤ 6 MB saat eksekusi)
- Test: `android/core/vision/src/test/java/com/scalemind/core/vision/FrameCompressorTest.kt`
- Test: `android/core/vision/src/test/java/com/scalemind/core/vision/VisionRuntimeCoordinatorTest.kt`

**Interfaces:**
- Consumes: Task 1–3.
- Produces:
  - `FrameCompressor.computeTargetSize(srcW, srcH, maxDim)` & `computePaddedRoi(box, srcW, srcH, paddingRatio = 0.14f)` & `compressBitmapToJpeg(...)`
  - `VisionModelManager`: `activeModelSpec: StateFlow<VisionModelSpec>`, `importCustomModel(modelUri, labelsUri?): Result<VisionModelSpec>`, `rollbackToDefault(reason: String)`, `resetToDefault()`
  - `LiteRtObjectDetector`: `load(spec: VisionModelSpec): Result<Unit>`, `detect(bitmap: Bitmap, rotationDeg: Int, trigger: TriggerReason): VisionDetectionSnapshot?`, `close()` (idempotent)
  - `CameraCaptureEngine`: `bind(lifecycleOwner, previewView?, onFrame)`, `unbind()` (idempotent)
  - `VisionRuntimeCoordinator`:
    - `val status: StateFlow<VisionBackendStatus>`
    - `val latestDetection: StateFlow<VisionDetectionSnapshot?>`
    - `val latestSnapshot: StateFlow<ImageSnapshot?>`
    - `fun setEnabled(enabled: Boolean)` (**Total Disable** teardown deterministik)
    - `fun updateConfig(config: VisionConfig)`
    - `fun onScaleReading(weightGrams: Float, isStable: Boolean, nowMs: Long)`
    - `fun attachUiSurface(lifecycleOwner: LifecycleOwner, previewView: PreviewView?)`
    - `fun detachUiSurface()`
    - `suspend fun captureFreshSnapshot(cropTopObject: Boolean = false): ImageSnapshot?`
    - `fun releaseAll()` (idempotent: `unbind()` → `detector.close()` → `executor.shutdownNow()` → clear cache)

- [ ] **Step 1: Tulis unit test gagal `FrameCompressorTest` & `VisionRuntimeCoordinatorTest`** menggunakan fake detector/camera ports (menguji: `setEnabled(false)` melepas kamera, menutup detector, mengosongkan `latestDetection`/`latestSnapshot`, dan aman dipanggil berulang kali; exception/OOM dari detector saat inferensi tidak melempar keluar dan memicu fallback `MODEL_ERROR_FALLBACK`; `setEnabled(false)` di tengah inferensi yang sedang berjalan tidak menyebabkan crash).
- [ ] **Step 2: Jalankan test untuk memastikan gagal.**
- [ ] **Step 3: Implementasikan `FrameCompressor`, `VisionModelManager`, `LiteRtObjectDetector` (`CPU + XNNPACK`, `numThreads = 2`, reusable buffers), `CameraCaptureEngine` (`STRATEGY_KEEP_ONLY_LATEST`, `640×480`), dan `VisionRuntimeCoordinator`.**
- [ ] **Step 4: Jalankan test hingga lulus** — `.\android\gradlew.bat -p android :core:vision:testDebugUnitTest`.
- [ ] **Step 5: Commit.**

---

### Task 5: Integrasi Parameter Konteks, Multimodal & Tool Keamanan di `:core:ai`

**Files:**
- Modify: `android/core/ai/src/main/java/com/scalemind/core/ai/contract/AgentContract.kt`
- Modify: `android/core/ai/src/main/java/com/scalemind/core/ai/memory/AgentContextBuilder.kt`
- Modify: `android/core/ai/src/main/java/com/scalemind/core/ai/mcp/ToolScopeFilter.kt`
- Modify: `android/core/ai/src/main/java/com/scalemind/core/ai/mcp/ScaleToolRegistry.kt`
- Modify: `android/core/ai/src/main/java/com/scalemind/core/ai/backend/OfflineCommandBackend.kt`
- Modify: `android/core/ai/src/main/java/com/scalemind/core/ai/backend/OpenAiCompatBackend.kt`
- Modify: `android/core/ai/src/main/java/com/scalemind/core/ai/backend/GeminiLiveBackend.kt`
- Test: `android/core/ai/src/test/java/com/scalemind/core/ai/VisionAiIntegrationTest.kt`

**Interfaces:**
- Produces:
  - `ImageAttachment(val jpegBytes: ByteArray, val mimeType: String = "image/jpeg", val width: Int, val height: Int, val source: String = "camera_snapshot")`
  - `AgentContextBuilder.buildPromptBlock(..., activeVisionSummary: String? = null)` (nol header `[VISION]` saat `null`/blank)
  - `ToolScopeFilter` parameter `visionEnabled: Boolean = false` (menyembunyikan `VISION_TOOLS` total saat `false`, menyertakan pada `ALL` dan `CONTEXTUAL` saat `true`, selalu mengecualikan dari `CORE`)
  - 2 tool `READ`: `vision_get_latest_detections` dan `vision_capture_snapshot`

- [ ] **Step 1: Tulis unit test gagal `VisionAiIntegrationTest`** mencakup:
  - `AgentContextBuilder` tidak menyisipkan `[VISION]` saat `activeVisionSummary == null`, dan menyisipkannya saat terisi.
  - `ToolScopeFilter` menyembunyikan kedua tool vision saat `visionEnabled == false` (bahkan pada mode `ALL`), dan menampilkannya saat `visionEnabled == true` pada `ALL` / `CONTEXTUAL` kata kunci visual, namun tetap tidak di `CORE`.
  - `ScaleToolRegistry` tetap memblokir seluruh perintah deny-list kalibrasi/OTA dan mendaftarkan 2 tool vision sebagai `READ`.
  - `OpenAiCompatBackend` (dengan `MockWebServer`): serialisasi multimodal `image_url`, degradasi teks saat provider non-vision, dan tidak menyimpan base64 ke history window.
  - `OfflineCommandBackend`: menjawab intent *"ada berapa benda?"* / *"kamu lihat apa?"* memakai ringkasan vision terbaru dan membalas jujur saat kosong/nonaktif.
- [ ] **Step 2: Jalankan test untuk memastikan gagal.**
- [ ] **Step 3: Implementasikan perubahan minimal di `:core:ai`.**
- [ ] **Step 4: Jalankan test hingga lulus** — `.\android\gradlew.bat -p android :core:ai:testDebugUnitTest`.
- [ ] **Step 5: Commit.**

---

### Task 6: Overlay `Canvas`, UI Assistant, Settings Total Disable & Wiring `:app`

**Files:**
- Create: `android/core/ui/src/main/java/com/scalemind/core/ui/vision/VisionBoundingBoxOverlay.kt`
- Modify: `android/app/src/main/AndroidManifest.xml`
- Modify: `android/feature/assistant/src/main/java/com/scalemind/feature/assistant/AssistantScreen.kt` (+ `values`/`values-in` strings)
- Modify: `android/app/src/main/java/com/scalemind/ai/...` (Settings UI section **Vision**, preferences persistence, runtime permission launcher *just-in-time*, `SmartScaleToolAdapters` wiring untuk 2 tool vision, injection `onScaleReading()` & `activeVisionSummary` hanya saat `isVisionEnabled == true`)

- [ ] **Step 1: Buat `VisionBoundingBoxOverlay`** Canvas-only mengikuti `LocalSkeuoColors` (nol `RenderEffect` blur).
- [ ] **Step 2: Tambahkan `CAMERA` permission + `uses-feature required="false"` di `android/app/src/main/AndroidManifest.xml`.**
- [ ] **Step 3: Tambahkan section Pengaturan → Vision** dengan:
  - **Master Toggle: Aktifkan Vision (Default: OFF / Total Disable)**
  - Saat OFF: sembunyikan/nonaktifkan kontrol kamera lanjutan & pastikan `VisionRuntimeCoordinator.setEnabled(false)` dipanggil.
  - Saat ON: tampilkan Mode Pemicu (`Event-Driven` default / `On-Demand`), Sensitivitas perubahan berat (`g`), Cooldown (`ms`), Resolusi Snapshot (`512` / `640` / `768 px`), info model aktif, tombol **Import Model Kustom (.tflite)**, **Import Label (.txt)**, dan **Reset ke Model Default**.
  - String lengkap EN (`values`) & ID (`values-in`).
- [ ] **Step 4: Hubungkan slot mini kamera & tombol *Scan / Tanya Kamera* di `AssistantScreen`** (dirender hanya saat `isVisionEnabled == true`), plus wiring `SmartScaleToolAdapters`, `AgentContextBuilder`, `ToolScopeFilter`, dan `ScaleProactiveEngine`.
- [ ] **Step 5: Jalankan verifikasi menyeluruh:**
  - `python scripts/validate_telemetry.py`
  - `python scripts/verify_metrology_math.py`
  - `.\android\gradlew.bat -p android :core:scale-link:testDebugUnitTest :core:ai:testDebugUnitTest :core:vision:testDebugUnitTest :app:assembleDebug`
- [ ] **Step 6: Commit.**

---

### Task 7: Uji Ketangguhan Perangkat Nyata & Checklist Rilis

- [ ] **Step 1: Verifikasi Total Disable di perangkat nyata** — Saat toggle OFF: cek logcat/profiler tidak ada pembukaan kamera, tidak ada thread `ScaleMindVision`, tidak ada kenaikan RAM dari LiteRT.
- [ ] **Step 2: Verifikasi Zero Conflict saat toggle ON** — Hubungkan timbangan ESP32 BT 20 Hz + jalankan `EVENT_DRIVEN` + lakukan TTS/PTT suara bersamaan selama 10 menit; pastikan tidak ada drop frame BT, ANR, OOM, atau panas berlebih.
- [ ] **Step 3: Verifikasi Toggle OFF mendadak & ganti tab** — Ubah toggle OFF saat inferensi aktif & berpindah tab; pastikan kamera terlepas segera dan tidak ada crash/residu proses.
- [ ] **Step 4: Verifikasi Import Model Kustom & Auto-Rollback** — Uji dengan file `.tflite` valid (sukses) dan file korup (fallback otomatis ke default + pesan error EN/ID).
- [ ] **Step 5: Catat ukuran APK final & latensi median/p95 Tier 1** di `CHANGELOG.md` atau dokumentasi rilis.

---

## Self-Review

- **Cakupan spec:** Seluruh poin spec termasuk Master Toggle **Total Disable** (default `false`), **Zero Conflict**, **parameter konteks terintegrasi**, **zero crash / zero heavy residue**, Hybrid Model Lifecycle (default + SAF import + rollback), `EVENT_DRIVEN` + `ON_DEMAND`, 2 tool `READ` aman, i18n EN/ID, dan uji perangkat nyata sudah memiliki task eksplisit.
- **Konsistensi tipe:** `VisionConfig`, `VisionTriggerMode`, `VisionBackendStatus`, `DetectedObject`, `VisionDetectionSnapshot`, `ImageSnapshot`, `ImageAttachment`, `VisionRuntimeCoordinator`, `ToolScopeFilter(visionEnabled)`, dan `AgentContextBuilder(activeVisionSummary)` konsisten antar Task 1–6.
- **Kepatuhan aturan repo:** Firmware `firmware/` dan `:core:scale-link` tidak diubah; deny-list kalibrasi/OTA utuh; tidak ada kode aplikasi yang diubah pada tahap penulisan plan ini.
