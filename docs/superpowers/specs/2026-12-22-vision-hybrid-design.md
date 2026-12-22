# Spesifikasi Desain — ScaleMind AI Hybrid 2-Tier Vision (`:core:vision`)

- **Tanggal:** 2026-12-22
- **Status:** Draft untuk tinjauan pengguna (belum ada perubahan kode)
- **Target:** Android APK (`android/`, `minSdk = 23`, `targetSdk = 35`, `compileSdk = 35`)
- **Acuan Keras:** [AGENTS.md](../../../AGENTS.md), [ARCHITECTURE.md](../../ARCHITECTURE.md), [PROTOCOL_CONTRACT.md](../../PROTOCOL_CONTRACT.md)

---

## 1. Tujuan & Latar Belakang

ScaleMind AI saat ini beroperasi sebagai timbangan pintar berbasis ESP32 WROOM Classic (telemetri metrologi deterministik 20 Hz via BT Classic SPP / BLE) yang dikendalikan oleh aplikasi Android AI-First 7 modul. Arsitektur Android saat ini belum memiliki subsistem kamera, dependensi CV/ML native, maupun kontrak lampiran gambar ke backend AI.

Dokumen ini mendefinisikan subsistem baru **`:core:vision`** dengan pendekatan **Hybrid 2-Tier Vision**:

1. **Tier 1 — On-Device Offline Detector (`LiteRT` / TFLite INT8):** Deteksi objek ringan lokal (YOLO-nano atau EfficientDet-Lite0 kuantisasi INT8) yang hemat daya, terisolasi di thread terpisah, dan mampu berjalan tanpa koneksi internet.
2. **Tier 2 — Cloud Multimodal Escalation:** Mengirim snapshot JPEG terkompresi (full-frame atau ROI crop dari bounding box Tier 1) beserta metadata metrologi ESP32 dan hasil label lokal ke `OpenAiCompatBackend` atau `GeminiLiveBackend` untuk eksperimen multifungsi dan tanya-jawab bebas.

### Keputusan Desain yang Sudah Disepakati
- **Arsitektur:** Hybrid 2-Tier (On-Device `LiteRT` INT8 + Cloud AI Agent multimodal).
- **Master Switch Pengaturan (`isVisionEnabled`):** Default **`false` (nonaktif)** hingga pengguna mengaktifkannya di menu **Pengaturan → Vision**. Saat nonaktif, berlaku **Total Disable**: nol alokasi kamera/CameraX, nol loading model/interpreter LiteRT di RAM, nol thread/executor aktif, nol cache frame, nol token prompt tambahan, dan tool vision tidak didaftarkan ke LLM.
- **Siklus Hidup Model:** Hybrid — **1 model mini default** tertanam di APK (`assets/models/`), ditambah **slot import model kustom lokal** (`.tflite` + `labels.txt`) melalui Android Storage Access Framework (SAF).
- **Strategi Pemicu Kamera & Inferensi (hanya saat `isVisionEnabled == true`):** Default **`EVENT_DRIVEN`** (aktif hemat 2–4 FPS + *auto-capture* saat bobot ESP32 baru & stabil ketika layar kamera/asisten aktif), dengan **opsi Pengaturan** untuk beralih ke **`ON_DEMAND`** (manual penuh).
- **Isolasi & Zero-Conflict:** Saat aktif, seluruh kerja CV berjalan pada single-thread executor terisolasi dengan *graceful teardown* tanpa residu proses/memori, dan tidak boleh mengganggu stream BT 20 Hz, `AudioPipelineManager` (mic/TTS), `RecipeRunnerEngine`, maupun `Dispatchers.Main`.
- **Integrasi Parameter Keseluruhan:** Status & ringkasan vision menjadi parameter konteks kelas satu (`VisionContextSnapshot`) yang terhubung ke `AgentContextBuilder`, `ScaleProactiveEngine`, `ContainerAndPriceMatcher`, `ToolScopeFilter`, dan `OfflineCommandBackend` saat aktif (dan otomatis *no-op* / kosong saat nonaktif).
- **Ketangguhan (Zero Crash & Zero Heavy Residue):** Batas error defensif (`Exception` + `OutOfMemoryError`), *deterministic release* (`unbindAll()` → `interpreter.close()` → `executor.shutdownNow()` → clear buffer/cache), dan *auto-rollback* model kustom rusak.
- **Batasan Keras:** Firmware `firmware/` tetap *read-only* (nol modifikasi). Modul `:core:scale-link` tidak diubah agar jalur telemetri 20 Hz tetap steril. Perintah kalibrasi/OTA tetap diblokir dari AI.

### Di Luar Ruang Lingkup (Non-Goals)
- Tidak menjalankan CV/YOLO pada mikrokontroler ESP32 WROOM Classic.
- Tidak menyediakan video streaming kontinu 30 FPS ke cloud LLM.
- Tidak menyertakan training pipeline model YOLO di dalam APK Android.
- Tidak mengubah skema protokol serial ESP32 (`PROTOCOL_CONTRACT.md`).
- Tidak mengganti atau melemahkan `ScaleToolRegistry` static deny-list.

---

## 2. Evaluasi Kompatibilitas & Batasan Arsitektur Saat Ini

| Komponen | Kondisi Saat Ini | Implikasi Desain `:core:vision` |
| :--- | :--- | :--- |
| **`firmware/`** | ESP32 WROOM Classic (Core 1: HX711 80 SPS + DSP; Core 0: BT 20 Hz + DS18B20 RMT). | Tetap murni metrologi. Seluruh pemrosesan CV dijalankan di Android. |
| **Modul Android** | 7 modul (`:app`, `:core:scale-link`, `:core:ui`, `:core:ai`, `:core:data`, `:feature:assistant`, `:feature:cockpit`), pure Kotlin + Compose + OkHttp + Room + Conscrypt. | Modul `:core:vision` ditambahkan sebagai modul library kedelapan tanpa mengganggu dependensi yang ada. |
| **Izin (`AndroidManifest.xml`)** | Belum ada `android.permission.CAMERA`. | Tambahkan `<uses-permission android:name="android.permission.CAMERA" />` + `<uses-feature android:name="android.hardware.camera.any" android:required="false" />`. |
| **OS Floor (`minSdk = 23`)** | Mendukung Android 6.0 hingga Android 15 (`targetSdk = 35`). | Wajib gunakan `CPU + XNNPACK` sebagai delegate default; hindari `NNAPI`/`GPU` delegate sebagai default karena instabilitas driver pada API 23–28. |
| **Rendering UI** | Canvas-only Skeuomorphic Modern (`LocalSkeuoColors`), tanpa `RenderEffect` blur. | Overlay bounding box & status vision digambar dengan Compose `Canvas` ringan. |
| **Lokalisasi (i18n)** | `values` (EN) dan `values-in` (ID) di setiap modul UI, `DynamicLocaleManager`. | Semua label UI, status izin, pesan error validasi model, dan deskripsi mode kamera wajib memiliki string EN & ID. |
| **Ukuran APK & ABI** | `isMinifyEnabled = false` pada `release` saat ini. | Model default wajib kuantisasi INT8 (≤ 6 MB) dan build rilis disarankan membatasi `abiFilters` ke `arm64-v8a` dan `armeabi-v7a` agar tambahan ukuran APK terjaga di kisaran ~10–16 MB. |

---

## 3. Peta Dependensi Modul

Mengikuti prinsip isolasi [ARCHITECTURE.md](../../ARCHITECTURE.md): **`:feature:*` tidak saling bergantung**; integrasi lintas sensor, vision, AI, dan database diikat oleh `:app`.

```text
:app (wiring CameraX lifecycle ↔ ScaleProactiveEngine ↔ ScaleToolRegistry ↔ Settings ↔ UI)
 ├── :feature:assistant ──> :core:ai, :core:ui
 ├── :feature:cockpit   ──> :core:ui, :core:data
 ├── :core:vision [BARU]──> :core:ui (DynamicLocaleManager & string resources saja)
 ├── :core:ai           ──> :core:ui
 ├── :core:data
 ├── :core:scale-link   ──> (TIDAK DIUBAH)
 └── :core:ui
```

### Perubahan Modul yang Diperlukan
1. **`android/settings.gradle.kts`:** Tambahkan `include(":core:vision")`.
2. **`android/gradle/libs.versions.toml`:** Tambahkan versi CameraX (`camera-core`, `camera-camera2`, `camera-lifecycle`, `camera-view`) dan LiteRT/TensorFlow Lite (`litert` atau `tensorflow-lite` + `tensorflow-lite-support` versi minimal stabil kompatibel `minSdk = 23`).
3. **`android/core/vision/` (Modul Baru):** Berisi engine kamera, trigger controller, detector LiteRT, manajemen model hybrid, compressor JPEG, dan model data deteksi.
4. **`android/core/ai/` (Perubahan Minimal):**
   - Tambah model `ImageAttachment(bytes, mimeType, width, height, source)`.
   - Dukung lampiran gambar opsional pada request multimodal `OpenAiCompatBackend` dan snapshot input `GeminiLiveBackend`.
   - Tambah 2 tool `READ`-only di `ScaleToolRegistry` (`vision_get_latest_detections`, `vision_capture_snapshot`).
   - Dukung jawaban cepat offline di `OfflineCommandBackend` menggunakan snapshot deteksi terbaru.
5. **`android/core/ui/` (Perubahan Minimal):** Tambah komponen reusable Compose `Canvas` overlay `VisionBoundingBoxOverlay` (konsisten dengan tema `LocalSkeuoColors`).
6. **`android/feature/assistant/` (Perubahan Minimal):** Slot UI opsional untuk menampilkan mini preview kamera/status deteksi, tombol *Scan / Tanya Kamera*, dan thumbnail snapshot yang dilampirkan ke pesan.
7. **`android/app/` (Wiring):** Permission launcher `CAMERA` *just-in-time*, binding preferensi `VisionTriggerMode` & model aktif, adapter `SmartScaleToolAdapters` untuk 2 tool vision, dan penyuntikan event bobot stabil ke `VisionTriggerController`.

---

## 4. Desain Rinci Modul `:core:vision`

Struktur paket yang diusulkan di `android/core/vision/src/main/java/com/scalemind/core/vision/`:

```text
com.scalemind.core.vision
 ├── contract/
 │    └── VisionModels.kt              # DetectedObject, VisionDetectionSnapshot, VisionTriggerMode, ModelSpec
 ├── camera/
 │    ├── CameraCaptureEngine.kt       # Wrapper CameraX Preview + ImageAnalysis (KEEP_ONLY_LATEST)
 │    └── FrameCompressor.kt           # Resize letterbox/aspect-ratio, optional ROI crop, JPEG compress
 ├── trigger/
 │    └── VisionTriggerController.kt   # State machine EVENT_DRIVEN vs ON_DEMAND, cooldown, stability gate
 ├── detector/
 │    ├── LiteRtObjectDetector.kt      # Interpreter LiteRT thread tunggal + reusable buffer + XNNPACK
 │    ├── YoloOutputParser.kt          # Parsing tensor output YOLO/EfficientDet + NMS murni JVM
 │    └── LabelMapParser.kt            # Parser labels.txt (trim, ignore comment/empty, fallback index)
 ├── model/
 │    ├── VisionModelManager.kt        # Bundled default + SAF import kustom + validasi tensor + rollback
 │    └── ModelTensorValidator.kt      # Validasi shape/dtype input & output sebelum aktivasi model
 └── ui/
      └── VisionOverlayCanvas.kt       # (opsional di :core:ui) Gambar bounding box + label + confidence
```

### 4.1 Kontrak Data Utama (`VisionModels.kt`)

```kotlin
enum class VisionTriggerMode {
    EVENT_DRIVEN, // Default: throttled 2–4 FPS + auto-capture saat bobot stabil baru
    ON_DEMAND     // Manual: hanya capture & inferensi saat tombol ditekan
}

data class NormalizedBox(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val areaRatio: Float get() = ((right - left).coerceAtLeast(0f) * (bottom - top).coerceAtLeast(0f))
}

data class DetectedObject(
    val classId: Int,
    val label: String,
    val confidence: Float,
    val box: NormalizedBox
)

data class VisionDetectionSnapshot(
    val objects: List<DetectedObject>,
    val modelId: String,
    val modelLabel: String,
    val inferenceMs: Long,
    val frameWidth: Int,
    val frameHeight: Int,
    val timestampMs: Long,
    val triggerReason: TriggerReason
)

enum class TriggerReason {
    LIVE_THROTTLED,
    SCALE_STABLE_CHANGE,
    MANUAL_CAPTURE,
    AI_TOOL_REQUEST
}

enum class VisionBackendStatus {
    IDLE,
    PERMISSION_REQUIRED,
    STARTING,
    ACTIVE,
    MODEL_ERROR_FALLBACK,
    CAMERA_UNAVAILABLE
}

data class VisionModelSpec(
    val id: String,
    val displayName: String,
    val isBundled: Boolean,
    val modelPath: String,
    val labelsPath: String?,
    val inputWidth: Int,
    val inputHeight: Int,
    val isQuantizedInt8: Boolean,
    val outputFormat: OutputTensorFormat
)

enum class OutputTensorFormat {
    YOLO_RAW,           // [1, N, 4+C] atau [1, 4+C, N]
    SSD_DETECTION_PACK  // Output standar TFLite Task/EfficientDet (boxes, classes, scores, count)
}
```

### 4.2 `CameraCaptureEngine`
- Menggunakan `ProcessCameraProvider` dengan `Preview` (resolusi target otomatis sesuai viewport mini) dan `ImageAnalysis`:
  - `setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)`
  - `setTargetResolution(Size(640, 480))` (membatasi beban CPU & memori konversi YUV→RGB di API 23–28).
  - Menjalankan analyzer pada **single-thread executor khusus** (`ScaleMindVision`).
- **Disiplin Lifecycle:** Kamera **wajib dilepas (`unbindAll`)** ketika:
  - Pengguna berpindah keluar dari tab/panel Vision & Assistant yang menampilkan kamera,
  - Activity masuk ke `ON_STOP` / layar mati,
  - Mode `ON_DEMAND` sedang idle (tidak dalam sesi capture aktif).
- Saat izin `CAMERA` belum diberikan atau ditolak, `CameraCaptureEngine` hanya memancarkan `VisionBackendStatus.PERMISSION_REQUIRED` tanpa melempar exception.

### 4.3 `VisionTriggerController` (State Machine)
Parameter default (dapat dikonfigurasi via `VisionConfig`):
- `mode`: default `VisionTriggerMode.EVENT_DRIVEN` (tersimpan di `SharedPreferences` / Settings).
- `minFrameIntervalMs`: `333L` (~3 FPS, rentang aman 2–4 FPS untuk `EVENT_DRIVEN`).
- `stableWeightDeltaGrams`: `5.0f` (perubahan berat minimal terhadap berat *last-triggered* untuk memicu *auto-capture* baru).
- `eventCooldownMs`: `1800L` (mencegah spam capture beruntun saat benda diletakkan/digeser).
- `minConfidence`: `0.45f`.
- `maxDetections`: `10`.

Aturan transisi:
- **`EVENT_DRIVEN`:**
  - Mengizinkan inferensi lokal *throttled* (`now - lastInferenceMs >= minFrameIntervalMs`) selama layar vision aktif.
  - Saat menerima event telemetri baru dengan `isStable == true` dan `abs(weightGrams - lastCapturedWeightGrams) >= stableWeightDeltaGrams` dan `now - lastEventCaptureMs >= eventCooldownMs`, controller menandai frame berikutnya sebagai `TriggerReason.SCALE_STABLE_CHANGE` dan menyimpan snapshot terkompresi di cache in-memory terbaru.
- **`ON_DEMAND`:**
  - Mengabaikan frame periodik & event berat (`shouldAnalyzeFrame() == false`).
  - Hanya mengizinkan 1 siklus capture+inferensi ketika `requestManualCapture()` (`MANUAL_CAPTURE`) atau `requestToolCapture()` (`AI_TOOL_REQUEST`) dipanggil.

### 4.4 `LiteRtObjectDetector` & `YoloOutputParser`
- Menggunakan satu instance `Interpreter` aktif yang dibuat dan ditutup pada thread detector yang sama (mencegah race condition/SIGSEGV).
- Opsi default interpreter:
  - `numThreads = 2` (optimal untuk stabilitas panas & tidak berebut core dengan audio/UI/BT).
  - `useXNNPACK = true` (default CPU cepat di Android).
  - NNAPI / GPU delegate **nonaktif secara default** (dapat disediakan sebagai toggle eksperimen lanjutan di masa depan, di luar scope Fase 1–3).
- Pre-processing menggunakan buffer yang dipakai ulang (*reusable* `ByteBuffer` & `IntArray`) untuk menekan GC pause.
- `YoloOutputParser` (murni Kotlin/JVM sehingga mudah di-unit-test tanpa emulator):
  - Mendukung kedua tata letak umum output YOLO: `[1, numAttrs, numBoxes]` (gaya YOLOv8/YOLO11) dan `[1, numBoxes, numAttrs]`, serta format pack `SSD_DETECTION_PACK` (gaya EfficientDet-Lite0).
  - Menangani dekuantisasi otomatis untuk tensor `UINT8`/`INT8` menggunakan parameter `scale` dan `zeroPoint` dari metadata tensor model.
  - Menerapkan *class-aware* atau *class-agnostic* **NMS** (default IoU threshold `0.45f`), lalu memangkas maksimal `maxDetections`.

### 4.5 `VisionModelManager` (Hybrid: Default + Slot Import Kustom)
1. **Model Default (Bundled):**
   - Lokasi: `android/core/vision/src/main/assets/models/default_detector_int8.tflite` + `default_labels.txt`.
   - Syarat ukuran: **≤ 6 MB** (kuantisasi INT8, input `320×320×3`).
   - Kandidat utama saat implementasi: `YOLOv8n-320-int8` atau `EfficientDet-Lite0-int8` (keduanya ringan dan memiliki lisensi/kompatibilitas TFLite yang luas; dipilih setelah benchmark latensi & ukuran file nyata).
2. **Import Model Kustom (SAF Local Storage):**
   - Pengguna memilih file `.tflite` (wajib) dan `.txt` labels (opsional) via `ACTION_OPEN_DOCUMENT` (tidak membutuhkan izin `READ_EXTERNAL_STORAGE` penuh di Android modern).
   - File disalin ke penyimpanan internal aplikasi: `context.filesDir/vision_models/<modelId>/model.tflite` & `labels.txt`.
   - Batas ukuran file import: peringatan jika > 50 MB, tolak jika > 100 MB (mencegah OOM di perangkat kelas rendah).
3. **Validasi Tensor (`ModelTensorValidator`):**
   Sebelum model kustom dijadikan aktif, lakukan validasi statis & *dry-run*:
   - File dapat dimuat oleh `LiteRT Interpreter` tanpa exception.
   - Input tensor harus 4D `[1, H, W, 3]` dengan `H` dan `W` dalam rentang `[160..640]` dan `dtype` ∈ `{UINT8, INT8, FLOAT32}`.
   - Output tensor cocok dengan salah satu pola yang didukung (`YOLO_RAW` atau `SSD_DETECTION_PACK`).
   - Jika validasi gagal atau terjadi runtime exception saat inferensi pertama: **hapus flag aktif model kustom, rollback otomatis ke model default**, set status `MODEL_ERROR_FALLBACK`, dan tampilkan pesan error lokal (EN/ID) yang menjelaskan penyebabnya.
4. **Reset ke Default:** Selalu tersedia tombol satu ketuk untuk kembali ke model default dan menghapus model kustom dari internal storage.

### 4.6 `FrameCompressor`
- Menghasilkan `ImageAttachment` JPEG:
  - Dimensi sisi terpanjang: `640 px` default (opsi `512 px` mode hemat token, `768 px` mode detail label/teks).
  - Kualitas JPEG: `75` (target ukuran file **30–80 KB** per snapshot).
  - **ROI Crop opsional:** Bila user meminta fokus pada benda di atas timbangan dan Tier 1 menemukan bounding box dominan, `FrameCompressor` dapat menambahkan padding 12–15% di sekitar box sebelum meng-encode JPEG agar token vision lebih hemat dan teks kemasan lebih terbaca.
  - Selalu menerapkan rotasi EXIF/ImageProxy `rotationDegrees` agar gambar yang diterima LLM tidak miring.
  - Tidak menyimpan gambar mentah ke disk secara permanen secara default (in-memory LRU cache berisi 1 snapshot terbaru saja).

---

## 5. Integrasi `:core:ai` & Kontrak Multimodal

### 5.1 Kontrak Lampiran Gambar
Pada `AgentContract.kt` di `:core:ai`:

```kotlin
data class ImageAttachment(
    val jpegBytes: ByteArray,
    val mimeType: String = "image/jpeg",
    val width: Int,
    val height: Int,
    val source: String = "camera_snapshot"
)
```

Pesan pengguna mendukung field opsional `attachments: List<ImageAttachment> = emptyList()`. Karena bersifat default kosong, seluruh pemanggilan teks/suara yang ada tetap **100% backward-compatible**.

### 5.2 Perilaku per Backend
1. **`OfflineCommandBackend`:**
   - Nol token, 100% offline.
   - Mendukung intent lokal baru (EN/ID) seperti *"ada berapa benda?"*, *"kamu lihat apa?"*, *"what do you see?"* dengan membaca `VisionDetectionSnapshot` terbaru.
   - Jika snapshot kosong atau kamera belum aktif, membalas jujur agar pengguna mengaktifkan kamera atau menekan *Scan*.
2. **`OpenAiCompatBackend`:**
   - Jika `attachments` tidak kosong, serialize `content` pesan user sebagai array multimodal standar OpenAI:
     - `{"type": "text", "text": "<konteks bobot/suhu/deteksi lokal + pertanyaan user>"}`
     - `{"type": "image_url", "image_url": {"url": "data:image/jpeg;base64,..."}}`
   - Tetap menghormati `VendorCompatibilityProfile`: jika preset provider tidak mendukung vision, kirim fallback teks saja (berisi ringkasan label Tier 1 + berat ESP32) dan beritahu pengguna secara singkat.
   - Tidak menyimpan string base64 gambar ke dalam history jangka panjang (hanya simpan teks ringkasan pada 16 giliran history window agar hemat token & RAM).
3. **`GeminiLiveBackend`:**
   - Mengirim frame JPEG terkompresi sebagai pesan `realtimeInput` (`mediaChunks` dengan `mimeType: "image/jpeg"`) **hanya saat snapshot diminta** (`MANUAL_CAPTURE`, `AI_TOOL_REQUEST`, atau `SCALE_STABLE_CHANGE` jika mode visual aktif), bukan streaming kontinu.
   - Audio PCM 16 kHz / 24 kHz tetap berjalan tanpa perubahan protokol.

### 5.3 Format Konteks Gabungan (Prompt Augmentation)
Saat user mengirim pertanyaan dengan snapshot, `:app` menyuntikkan ringkasan ringkas terstruktur sebelum teks pertanyaan:

```text
[ScaleContext weight_g=124.5 stable=true temp_c=28.4 unit=g]
[VisionLocal model=default detections="bottle(0.87), cup(0.61)" age_ms=420]
Pertanyaan pengguna: Ini benda apa dan kira-kira berapa berat bersihnya?
```

Format ini deterministik, mudah dipahami LLM, dan tetap berguna bahkan bila model cloud tidak mendukung gambar.

### 5.4 Tool Baru pada `ScaleToolRegistry` (Keamanan `READ`)

Kedua tool berikut **hanya membaca** (`ToolSafetyLevel.READ`), tidak pernah memicu aksi destruktif, dan tidak mengubah deny-list kalibrasi/OTA:

| Nama Tool | Level | Input | Output JSON |
| :--- | :--- | :--- | :--- |
| `vision_get_latest_detections` | `READ` | `{}` | `{available, model, mode, age_ms, objects: [{label, confidence, box, area_ratio}]}` |
| `vision_capture_snapshot` | `READ` | `{crop_top_object?: boolean}` | `{captured, width, height, byte_size, local_objects: [...], note}` *(melampirkan snapshot ke giliran AI bila backend mendukung vision)* |

Integrasi dengan `ToolScopeFilter`:
- Masuk pada mode **`ALL`** dan **`CONTEXTUAL`** (ketika pengguna berada di layar Assistant/Vision atau menyebut kata kunci visual seperti *lihat, kamera, foto, scan, benda apa*).
- Tetap dikecualikan dari **`CORE`** (8 tool inti) untuk menjaga penghematan token ekstrem.

---

## 6. UI/UX & Pengaturan Pengguna

### 6.1 Komponen UI (Mengikuti Design System Skeuomorphic Modern)
- **Panel Kamera Kompak di `:feature:assistant`:**
  - Dapat diciutkan/diperluas agar tidak menutupi `AgentAvatarLcd` dan transkrip.
  - Overlay `Canvas` menampilkan bounding box tipis + label + skor `%` (tanpa efek blur berat).
  - Status badge kecil: `EVENT` / `MANUAL`, latensi ms lokal, dan indikator model (`Default` / nama model kustom).
  - Tombol aksi cepat: **Scan / Tanya Kamera** (mengambil snapshot + langsung siap dikirim bersama suara/teks).
- **Feedback `AgentEmotion`:** Saat memproses snapshot cloud, avatar berpindah ke state berpikir seperti biasa tanpa panggilan LLM tambahan.

### 6.2 Opsi di Layar Pengaturan (`:app`)
- **Mode Pemicu Vision:** `Event-Driven (Otomatis)` *(default)* vs `On-Demand (Manual)`.
- **Sensitivitas Event-Driven:** Ambang perubahan berat stabil (default `5 g`), jeda cooldown (default `1,8 s`).
- **Model Deteksi Lokal:**
  - Info model aktif (nama, ukuran input, tipe tensor, status validasi).
  - Tombol **Import Model Kustom (.tflite)** & **Import Label (.txt)**.
  - Tombol **Kembali ke Model Default**.
- **Kompresi Snapshot AI Cloud:** Resolusi `512 px` (Hemat) / `640 px` (Standar) / `768 px` (Detail Label).

---

## 7. Penanganan Error, Stabilitas & Privasi

| Skenario Error | Penanganan yang Diwajibkan |
| :--- | :--- |
| Izin `CAMERA` ditolak | Tampilkan state `PERMISSION_REQUIRED` + tombol buka Pengaturan; seluruh fitur timbangan, resep, niaga, dan chat suara/teks tetap 100% berfungsi. |
| Perangkat tidak punya kamera / kamera dipakai aplikasi lain | Tangkap exception CameraX → set status `CAMERA_UNAVAILABLE`, tampilkan banner informatif non-blocking, otomatis coba ulang hanya saat pengguna menekan retry. |
| Model `.tflite` kustom korup / tensor tidak cocok | Tolak aktivasi sebelum runtime; bila crash saat *dry-run*, rollback ke model default, set `MODEL_ERROR_FALLBACK`, dan beri pesan error spesifik. |
| Memori rendah / OOM saat decode frame | Gunakan `STRATEGY_KEEP_ONLY_LATEST`, resolusi analisis ≤ `640×480`, reuse buffer, dan tangkap `OutOfMemoryError` pada wrapper resize/compress agar tidak menjatuhkan proses BT 20 Hz. |
| Provider AI cloud tidak mendukung gambar | Otomatis degradasi ke konteks teks saja (ringkasan deteksi Tier 1 + bobot ESP32). |
| Privasi data visual | Tidak ada unggahan gambar ke cloud **tanpa** aksi eksplisit pengguna (tanya/kirim/capture) atau tool call aktif; tidak menyimpan foto ke galeri publik maupun cache disk permanen. |

---

## 8. Strategi Pengujian & Kriteria Verifikasi

1. **Unit Test JVM — `:core:vision` (`testDebugUnitTest`):**
   - `VisionTriggerControllerTest`: verifikasi throttle `EVENT_DRIVEN`, gate `isStable`, delta berat `>= 5 g`, cooldown `1800 ms`, dan mode `ON_DEMAND` yang benar-benar menolak frame otomatis.
   - `YoloOutputParserTest`: parsing tensor `[1, 84, N]`, `[1, N, 84]`, `SSD_DETECTION_PACK`, dekuantisasi INT8/UINT8, filter confidence, dan NMS IoU.
   - `LabelMapParserTest`: file label kosong, baris komentar, whitespace, dan fallback indeks kelas.
   - `ModelTensorValidatorTest`: validasi bentuk tensor valid vs tidak valid (ranking salah, channel ≠ 3, dimensi di luar batas).
   - `FrameCompressorTest`: kalkulasi resize proporsional dan padding ROI crop (clamp ke `[0..1]`).
2. **Unit Test JVM — `:core:ai` (`testDebugUnitTest`):**
   - Verifikasi serialisasi JSON multimodal pada `OpenAiCompatBackend` (termasuk fallback teks saat provider non-vision) dan memastikan base64 gambar tidak disimpan ke history window.
   - Verifikasi `ScaleToolRegistry` memasukkan `vision_get_latest_detections` & `vision_capture_snapshot` sebagai `READ` dan deny-list kalibrasi/OTA tidak berubah.
3. **Verifikasi Wajib Repo:**
   - `python scripts/validate_telemetry.py`
   - `python scripts/verify_metrology_math.py`
   - `./gradlew :core:scale-link:testDebugUnitTest :core:ai:testDebugUnitTest :core:vision:testDebugUnitTest :app:assembleDebug`
4. **Uji Perangkat Nyata (Gate Sebelum Rilis):**
   - Minimal 1 perangkat Android kelas bawah/menengah (API ≤ 29 bila tersedia) dan 1 perangkat modern (API 33+).
   - Cek: ukuran APK final, puncak RAM saat kamera aktif + BT 20 Hz, latensi inferensi median/p95 Tier 1, suhu setelah 10 menit mode `EVENT_DRIVEN`, dan pelepasan kamera saat pindah tab/minimize.

---

## 9. Roadmap Implementasi Bertahap

| Fase | Ruang Lingkup | Deliverable & Nilai Langsung |
| :--- | :--- | :--- |
| **Fase 1** | Fondasi `:core:vision` + CameraX + `FrameCompressor` + izin `CAMERA` + mode `ON_DEMAND` + kontrak multimodal `:core:ai` + 2 tool `READ`. | Pengguna langsung bisa mengambil snapshot dari kamera dan bertanya multifungsi ke `OpenAiCompatBackend` / `GeminiLiveBackend` dengan konteks berat & suhu ESP32. |
| **Fase 2** | `LiteRtObjectDetector` + 1 model INT8 default (`assets/models/`) + `YoloOutputParser` + overlay `Canvas` + `VisionTriggerController` (`EVENT_DRIVEN` default + toggle `ON_DEMAND` di Pengaturan) + jawaban cepat `OfflineCommandBackend`. | Deteksi objek offline lokal aktif otomatis secara hemat saat bobot stabil berubah, plus pengalaman multimodal hybrid penuh. |
| **Fase 3** | `VisionModelManager` + `ModelTensorValidator` + SAF import `.tflite` & `labels.txt` + auto-rollback + pengaturan resolusi kompresi & sensitivitas event. | Pengguna bebas bereksperimen mengganti model YOLO kustom lokal tanpa rebuild APK, dengan jaring pengaman otomatis ke model default. |

---

## 10. Checklist Risiko Terbuka (Untuk Diverifikasi Saat Perencanaan)

- Pilihan model default final (`YOLOv8n-320-int8` vs `EfficientDet-Lite0-int8`) akan ditentukan melalui uji benchmark ukuran file (target ≤ 6 MB) dan latensi inferensi di perangkat target pada awal Fase 2.
- Verifikasi versi terbaru library `LiteRT` (`com.google.ai.edge.litert`) vs `org.tensorflow:tensorflow-lite` terhadap kompatibilitas `minSdk = 23` dan AGP `8.7.3` / Kotlin `2.0.21` saat masuk tahap rencana implementasi.
