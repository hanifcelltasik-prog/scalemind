package com.scalemind.core.vision.model

import android.content.Context
import android.net.Uri
import com.scalemind.core.vision.contract.OutputTensorFormat
import com.scalemind.core.vision.contract.VisionModelSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream

/**
 * Manages the bundled default INT8 model plus user-imported custom `.tflite` / `labels.txt` files
 * copied safely into app-internal storage via Android SAF URIs.
 */
class VisionModelManager(
    private val context: Context,
) {
    private val prefs by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private val modelsRoot: File
        get() = File(context.filesDir, "vision_models").apply { mkdirs() }

    private val _activeModelSpec = MutableStateFlow(loadPersistedOrDefault())
    val activeModelSpec: StateFlow<VisionModelSpec> = _activeModelSpec.asStateFlow()

    private val _lastFallbackReason = MutableStateFlow<String?>(null)
    val lastFallbackReason: StateFlow<String?> = _lastFallbackReason.asStateFlow()

    fun hasBundledDefaultAsset(): Boolean = runCatching {
        context.assets.open(DEFAULT_MODEL_ASSET).use { it.available() > 0 }
    }.getOrDefault(false)

    fun defaultModelSpec(): VisionModelSpec = VisionModelSpec(
        id = DEFAULT_MODEL_ID,
        displayName = "EfficientDet-Lite0 INT8 (Default)",
        isBundled = true,
        modelPath = DEFAULT_MODEL_ASSET,
        labelsPath = DEFAULT_LABELS_ASSET,
        inputWidth = 320,
        inputHeight = 320,
        isQuantizedInt8 = true,
        outputFormat = OutputTensorFormat.SSD_DETECTION_PACK,
    )

    fun importCustomModel(
        modelUri: Uri,
        labelsUri: Uri? = null,
        displayName: String = "Custom Model",
    ): Result<VisionModelSpec> {
        return runCatching {
            val targetDir = File(modelsRoot, "custom_${System.currentTimeMillis()}").apply { mkdirs() }
            val modelFile = File(targetDir, "model.tflite")

            context.contentResolver.openInputStream(modelUri)?.use { input ->
                FileOutputStream(modelFile).use { output ->
                    val bytesCopied = copyWithLimit(input, output, ModelTensorValidator.MAX_FILE_BYTES)
                    val sizeCheck = ModelTensorValidator.validateFileSize(bytesCopied)
                    if (sizeCheck is ModelValidationResult.Invalid) {
                        targetDir.deleteRecursively()
                        throw IllegalArgumentException(sizeCheck.reason)
                    }
                }
            } ?: throw IllegalStateException("Cannot open model URI")

            if (!hasTfliteMagicHeader(modelFile)) {
                targetDir.deleteRecursively()
                throw IllegalArgumentException("File is not a valid TensorFlow Lite FlatBuffer model (missing TFL3 header)")
            }

            val labelsFile = if (labelsUri != null) {
                File(targetDir, "labels.txt").also { dst ->
                    context.contentResolver.openInputStream(labelsUri)?.use { input ->
                        FileOutputStream(dst).use { output ->
                            copyWithLimit(input, output, MAX_LABELS_BYTES)
                        }
                    }
                }
            } else {
                null
            }

            // Clean old custom dirs to avoid heavy disk residue
            modelsRoot.listFiles()?.forEach { child ->
                if (child.isDirectory && child.absolutePath != targetDir.absolutePath) {
                    child.deleteRecursively()
                }
            }

            val spec = VisionModelSpec(
                id = targetDir.name,
                displayName = displayName.ifBlank { "Custom Model" }.take(48),
                isBundled = false,
                modelPath = modelFile.absolutePath,
                labelsPath = labelsFile?.takeIf { it.exists() }?.absolutePath,
                inputWidth = 320,
                inputHeight = 320,
                isQuantizedInt8 = true,
                outputFormat = OutputTensorFormat.YOLO_RAW_CH_FIRST,
            )
            persistSpec(spec)
            _lastFallbackReason.value = null
            _activeModelSpec.value = spec
            spec
        }
    }

    fun updateActiveSpecMetadata(spec: VisionModelSpec) {
        if (!spec.isBundled) persistSpec(spec)
        _activeModelSpec.value = spec
    }

    fun rollbackToDefault(reason: String) {
        clearPersistedCustom()
        _lastFallbackReason.value = reason
        _activeModelSpec.value = defaultModelSpec()
    }

    fun resetToDefault() {
        clearPersistedCustom()
        runCatching { modelsRoot.deleteRecursively() }
        _lastFallbackReason.value = null
        _activeModelSpec.value = defaultModelSpec()
    }

    private fun loadPersistedOrDefault(): VisionModelSpec {
        val modelPath = prefs.getString(KEY_CUSTOM_MODEL_PATH, null)
        if (modelPath.isNullOrBlank()) return defaultModelSpec()
        val modelFile = File(modelPath)
        if (!modelFile.exists() || modelFile.length() <= 0L) {
            clearPersistedCustom()
            return defaultModelSpec()
        }
        val labelsPath = prefs.getString(KEY_CUSTOM_LABELS_PATH, null)
            ?.takeIf { File(it).exists() }
        val fmtName = prefs.getString(KEY_CUSTOM_FORMAT, OutputTensorFormat.YOLO_RAW_CH_FIRST.name)
        val fmt = OutputTensorFormat.entries.firstOrNull { it.name == fmtName }
            ?: OutputTensorFormat.YOLO_RAW_CH_FIRST
        return VisionModelSpec(
            id = prefs.getString(KEY_CUSTOM_ID, "custom") ?: "custom",
            displayName = prefs.getString(KEY_CUSTOM_NAME, "Custom Model") ?: "Custom Model",
            isBundled = false,
            modelPath = modelPath,
            labelsPath = labelsPath,
            inputWidth = prefs.getInt(KEY_CUSTOM_WIDTH, 320),
            inputHeight = prefs.getInt(KEY_CUSTOM_HEIGHT, 320),
            isQuantizedInt8 = prefs.getBoolean(KEY_CUSTOM_QUANTIZED, true),
            outputFormat = fmt,
        )
    }

    private fun persistSpec(spec: VisionModelSpec) {
        prefs.edit()
            .putString(KEY_CUSTOM_ID, spec.id)
            .putString(KEY_CUSTOM_NAME, spec.displayName)
            .putString(KEY_CUSTOM_MODEL_PATH, spec.modelPath)
            .putString(KEY_CUSTOM_LABELS_PATH, spec.labelsPath)
            .putInt(KEY_CUSTOM_WIDTH, spec.inputWidth)
            .putInt(KEY_CUSTOM_HEIGHT, spec.inputHeight)
            .putBoolean(KEY_CUSTOM_QUANTIZED, spec.isQuantizedInt8)
            .putString(KEY_CUSTOM_FORMAT, spec.outputFormat.name)
            .apply()
    }

    private fun clearPersistedCustom() {
        prefs.edit()
            .remove(KEY_CUSTOM_ID)
            .remove(KEY_CUSTOM_NAME)
            .remove(KEY_CUSTOM_MODEL_PATH)
            .remove(KEY_CUSTOM_LABELS_PATH)
            .remove(KEY_CUSTOM_WIDTH)
            .remove(KEY_CUSTOM_HEIGHT)
            .remove(KEY_CUSTOM_QUANTIZED)
            .remove(KEY_CUSTOM_FORMAT)
            .apply()
    }

    companion object {
        const val DEFAULT_MODEL_ID = "default_efficientdet_lite0_int8"
        const val DEFAULT_MODEL_ASSET = "models/default_detector_int8.tflite"
        const val DEFAULT_LABELS_ASSET = "models/default_labels.txt"
        const val MAX_LABELS_BYTES: Long = 1L * 1024L * 1024L

        internal fun copyWithLimit(input: InputStream, output: OutputStream, maxBytes: Long): Long {
            val buffer = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > maxBytes) {
                    throw IllegalArgumentException("Imported file exceeds $maxBytes byte limit")
                }
                output.write(buffer, 0, read)
            }
            return total
        }

        internal fun hasTfliteMagicHeader(file: File): Boolean {
            if (!file.exists() || file.length() < 8L) return false
            val header = ByteArray(8)
            val read = file.inputStream().use { it.read(header) }
            if (read < 8) return false
            return header[4] == 'T'.code.toByte() &&
                header[5] == 'F'.code.toByte() &&
                header[6] == 'L'.code.toByte() &&
                header[7] == '3'.code.toByte()
        }

        private const val PREFS_NAME = "scalemind_vision_prefs"
        private const val KEY_CUSTOM_ID = "custom_id"
        private const val KEY_CUSTOM_NAME = "custom_name"
        private const val KEY_CUSTOM_MODEL_PATH = "custom_model_path"
        private const val KEY_CUSTOM_LABELS_PATH = "custom_labels_path"
        private const val KEY_CUSTOM_WIDTH = "custom_width"
        private const val KEY_CUSTOM_HEIGHT = "custom_height"
        private const val KEY_CUSTOM_QUANTIZED = "custom_quantized"
        private const val KEY_CUSTOM_FORMAT = "custom_format"
    }
}
