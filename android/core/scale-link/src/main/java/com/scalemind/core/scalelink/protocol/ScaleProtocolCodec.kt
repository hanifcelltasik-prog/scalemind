package com.scalemind.core.scalelink.protocol

import java.util.Locale

enum class LoadCellType(
    val wireId: Int,
    val defaultCapacityG: Float,
    val defaultReadabilityG: Float,
    val defaultAztG: Float,
    val defaultDeadbandG: Float,
    val defaultMvPerV: Float,
) {
    BAR_PRECISION(0, 1000f, 0.01f, 0.04f, 0.03f, 1.0f),
    BAR_STANDARD(1, 5000f, 0.02f, 0.08f, 0.05f, 1.0f),
    PLATFORM_HEAVY(2, 50_000f, 1.0f, 2.5f, 1.5f, 2.0f),
    HALF_BRIDGE(3, 150_000f, 1.0f, 5.0f, 3.0f, 1.0f),
    S_TYPE(4, 20_000f, 0.5f, 0.8f, 0.5f, 2.0f),
    CUSTOM(5, 5000f, 0.01f, 0.08f, 0.05f, 2.0f);

    companion object {
        fun fromWireId(id: Int?): LoadCellType =
            entries.firstOrNull { it.wireId == id } ?: BAR_STANDARD
    }
}

enum class FilterPreset(val wireId: Int) {
    BALANCED(0),
    FAST(1),
    PRECISION(2);

    companion object {
        fun fromWireId(id: Int?): FilterPreset =
            entries.firstOrNull { it.wireId == id } ?: BALANCED
    }
}

data class TelemetryFrame(
    val weightGrams: Float,
    val temperatureCelsius: Float?,
    val isStable: Boolean,
    val timestampMs: Long,
    val checksumHex: String,
    val hx711Ok: Boolean = true,
    val overload: Boolean = false,
    val saturated: Boolean = false,
)

data class AckFrame(
    val command: String,
    val ok: Boolean,
    val error: String? = null,
    val firmwareVersion: String? = null,
    val calibrated: Boolean? = null,
    val partition: String? = null,
    val scaleFactor: Float? = null,
    val zeroOffset: Long? = null,
    val tempOffsetCelsius: Float? = null,
    val hx711Ready: Boolean? = null,
    val rawAdc: Long? = null,
    val tempOk: Boolean? = null,
    val rateHz: Int? = null,
    val heapFreeBytes: Long? = null,
    val uptimeSeconds: Long? = null,
    // v1.2 calibration / NVS v3 / loadcell fields
    val nvsStatus: String? = null,
    val calFlags: Int? = null,
    val calCount: Int? = null,
    val loadCellType: Int? = null,
    val filterPreset: Int? = null,
    val capacityGrams: Float? = null,
    val readabilityGrams: Float? = null,
    val aztBandGrams: Float? = null,
    val zeroDeadbandGrams: Float? = null,
    val thermalDriftCoeff: Float? = null,
    val tempCalRef: Float? = null,
    val overloadPct: Float? = null,
    val ratedMvPerV: Float? = null,
    val refMassGrams: Float? = null,
    val spsHz: Float? = null,
    val noiseRmsGrams: Float? = null,
    val p2pAdc: Long? = null,
    val overload: Boolean? = null,
    val saturated: Boolean? = null,
    // v1.3 physical button & device identity fields
    val action: String? = null,
    val deviceName: String? = null,
    val hasButton: Boolean? = null,
    val timestampMs: Long = 0L,
)

enum class LedTarget(val wireName: String) {
    BT("BT"),
    TEMP("TEMP"),
}

enum class LedPulseMode(val wireName: String) {
    IDLE("IDLE"),
    LISTEN("LISTEN"),
    THINK("THINK"),
    ALERT("ALERT"),
}

sealed interface ScalePacket {
    data class Telemetry(val frame: TelemetryFrame) : ScalePacket
    data class Ack(val ack: AckFrame) : ScalePacket
}

sealed interface ScaleCommand {
    data object Tare : ScaleCommand
    data object CalibrateZero : ScaleCommand
    data class Calibrate(val referenceGrams: Float) : ScaleCommand
    data class CalibrateTemperature(val referenceCelsius: Float) : ScaleCommand
    data object CalStatus : ScaleCommand
    data class SetLoadCellConfig(
        val type: LoadCellType,
        val capacityGrams: Float,
        val usePresetDefaults: Boolean = true,
        val filterPreset: FilterPreset? = null,
        val readabilityGrams: Float? = null,
        val aztBandGrams: Float? = null,
        val zeroDeadbandGrams: Float? = null,
        val thermalDriftCoeff: Float? = null,
        val overloadPct: Float? = null,
        val ratedMvPerV: Float? = null,
    ) : ScaleCommand
    data object FactoryReset : ScaleCommand
    data object SysInfo : ScaleCommand
    data object Ping : ScaleCommand
    data class StreamRate(val hz: Int) : ScaleCommand
    data class LedPulse(val target: LedTarget, val mode: LedPulseMode) : ScaleCommand
    data class OtaBegin(val sizeBytes: Long, val crc32Hex: String) : ScaleCommand
    data object OtaConfirm : ScaleCommand
}

object ScaleProtocolCodec {
    private const val CHECKSUM_MARKER = ",\"cs\":\""
    private val HEX_2_REGEX = Regex("^[0-9A-F]{2}$")
    val SUPPORTED_STREAM_RATES_HZ: Set<Int> = setOf(5, 10, 20)

    fun normalizeStreamRateHz(hz: Int): Int = when {
        hz <= 5 -> 5
        hz <= 10 -> 10
        else -> 20
    }

    fun computeXorChecksum(payloadWithoutCs: String): String {
        var xorVal = 0
        for (byte in payloadWithoutCs.toByteArray(Charsets.UTF_8)) {
            xorVal = xorVal xor (byte.toInt() and 0xFF)
        }
        return String.format(Locale.US, "%02X", xorVal)
    }

    fun encodeCommand(command: ScaleCommand): String = when (command) {
        ScaleCommand.Tare -> "{\"cmd\":\"TARE\"}\r\n"
        ScaleCommand.CalibrateZero -> "{\"cmd\":\"CAL_ZERO\"}\r\n"
        is ScaleCommand.Calibrate -> {
            val safeMass = if (command.referenceGrams.isFinite() && command.referenceGrams > 0f) {
                command.referenceGrams
            } else {
                0f
            }
            String.format(Locale.US, "{\"cmd\":\"CAL\",\"val\":%.2f}\r\n", safeMass)
        }
        is ScaleCommand.CalibrateTemperature -> {
            val safeTemp = if (command.referenceCelsius.isFinite()) command.referenceCelsius else 0f
            String.format(Locale.US, "{\"cmd\":\"CAL_TEMP\",\"val\":%.2f}\r\n", safeTemp)
        }
        ScaleCommand.CalStatus -> "{\"cmd\":\"CAL_STATUS\"}\r\n"
        is ScaleCommand.SetLoadCellConfig -> {
            val sb = StringBuilder()
            sb.append(
                String.format(
                    Locale.US,
                    "{\"cmd\":\"SET_LOADCELL\",\"type\":%d,\"cap_g\":%.1f,\"preset\":%d",
                    command.type.wireId,
                    command.capacityGrams.coerceIn(50f, 500_000f),
                    if (command.usePresetDefaults) 1 else 0,
                ),
            )
            command.filterPreset?.let { sb.append(",\"flt\":").append(it.wireId) }
            command.readabilityGrams?.takeIf { it.isFinite() && it > 0f }?.let {
                sb.append(String.format(Locale.US, ",\"res_g\":%.3f", it))
            }
            command.aztBandGrams?.takeIf { it.isFinite() && it >= 0f }?.let {
                sb.append(String.format(Locale.US, ",\"azt_g\":%.3f", it))
            }
            command.zeroDeadbandGrams?.takeIf { it.isFinite() && it >= 0f }?.let {
                sb.append(String.format(Locale.US, ",\"dz_g\":%.3f", it))
            }
            command.thermalDriftCoeff?.takeIf { it.isFinite() }?.let {
                sb.append(String.format(Locale.US, ",\"k_temp\":%.4f", it))
            }
            command.overloadPct?.takeIf { it.isFinite() }?.let {
                sb.append(String.format(Locale.US, ",\"ovl_pct\":%.0f", it.coerceIn(100f, 150f)))
            }
            command.ratedMvPerV?.takeIf { it.isFinite() && it > 0f }?.let {
                sb.append(String.format(Locale.US, ",\"mv_v\":%.2f", it))
            }
            sb.append("}\r\n")
            sb.toString()
        }
        ScaleCommand.FactoryReset -> "{\"cmd\":\"FACTORY_RESET\"}\r\n"
        ScaleCommand.SysInfo -> "{\"cmd\":\"SYS_INFO\"}\r\n"
        ScaleCommand.Ping -> "{\"cmd\":\"PING\"}\r\n"
        is ScaleCommand.StreamRate -> String.format(
            Locale.US,
            "{\"cmd\":\"STREAM_RATE\",\"hz\":%d}\r\n",
            normalizeStreamRateHz(command.hz),
        )
        is ScaleCommand.LedPulse -> String.format(
            Locale.US,
            "{\"cmd\":\"LED_PULSE\",\"target\":\"%s\",\"mode\":\"%s\"}\r\n",
            command.target.wireName,
            command.mode.wireName,
        )
        is ScaleCommand.OtaBegin -> {
            val safeCrc = command.crc32Hex.trim().uppercase(Locale.US).filter { it in '0'..'9' || it in 'A'..'F' }.take(8)
            String.format(
                Locale.US,
                "{\"cmd\":\"OTA_BEGIN\",\"size\":%d,\"crc32\":\"%s\"}\r\n",
                command.sizeBytes.coerceAtLeast(0L),
                safeCrc,
            )
        }
        ScaleCommand.OtaConfirm -> "{\"cmd\":\"OTA_CONFIRM\"}\r\n"
    }

    /**
     * Validates 2-digit uppercase hex XOR checksum BEFORE parsing JSON fields.
     */
    fun parsePacket(rawLine: String): Result<ScalePacket> {
        val line = rawLine.trim()
        val markerIdx = line.lastIndexOf(CHECKSUM_MARKER)
        if (markerIdx <= 0 || !line.endsWith("\"}")) {
            return Result.failure(IllegalArgumentException("Missing trailing cs field"))
        }

        val payloadPrefix = line.substring(0, markerIdx)
        val actualCs = line.substring(markerIdx + CHECKSUM_MARKER.length, line.length - 2)
        if (!HEX_2_REGEX.matches(actualCs)) {
            return Result.failure(IllegalArgumentException("Invalid checksum format: $actualCs"))
        }

        val expectedCs = computeXorChecksum(payloadPrefix)
        if (expectedCs != actualCs) {
            return Result.failure(IllegalArgumentException("Checksum mismatch: expected=$expectedCs actual=$actualCs"))
        }

        val fields = parseFlatJsonObject(line).getOrElse {
            return Result.failure(it)
        }

        return if (fields.containsKey("w")) {
            parseTelemetryFields(fields, actualCs).map { ScalePacket.Telemetry(it) }
        } else if (fields.containsKey("ack")) {
            parseAckFields(fields).map { ScalePacket.Ack(it) }
        } else {
            Result.failure(IllegalArgumentException("Unknown packet type"))
        }
    }

    private fun parseTelemetryFields(fields: Map<String, JsonToken>, cs: String): Result<TelemetryFrame> {
        val w = (fields["w"] as? JsonToken.Number)?.value?.toFloat()?.takeIf { it.isFinite() }
            ?: return Result.failure(IllegalArgumentException("Missing or non-numeric 'w'"))

        val t = when (val tTok = fields["t"]) {
            JsonToken.Null -> null
            is JsonToken.Number -> tTok.value.toFloat().takeIf { it.isFinite() }
                ?: return Result.failure(IllegalArgumentException("Non-finite 't'"))
            else -> return Result.failure(IllegalArgumentException("Missing or invalid 't'"))
        }

        val stLong = (fields["st"] as? JsonToken.Number)?.takeIf { !it.isDecimal }?.value?.toLong()
            ?: return Result.failure(IllegalArgumentException("Missing or invalid 'st'"))
        if (stLong != 0L && stLong != 1L) {
            return Result.failure(IllegalArgumentException("Invalid stability flag st=$stLong"))
        }

        val ts = (fields["ts"] as? JsonToken.Number)?.takeIf { !it.isDecimal && it.value >= 0.0 }?.value?.toLong()
            ?: return Result.failure(IllegalArgumentException("Missing or invalid 'ts'"))

        val hx711Ok = (fields["hx"] as? JsonToken.Number)?.takeIf { !it.isDecimal }?.value?.toLong()?.let { it != 0L } ?: true
        val overload = (fields["ovl"] as? JsonToken.Number)?.takeIf { !it.isDecimal }?.value?.toLong()?.let { it != 0L } ?: false
        val saturated = (fields["sat"] as? JsonToken.Number)?.takeIf { !it.isDecimal }?.value?.toLong()?.let { it != 0L } ?: false

        return Result.success(
            TelemetryFrame(
                weightGrams = w,
                temperatureCelsius = t,
                isStable = stLong == 1L,
                timestampMs = ts,
                checksumHex = cs,
                hx711Ok = hx711Ok,
                overload = overload,
                saturated = saturated,
            )
        )
    }

    private fun parseAckFields(fields: Map<String, JsonToken>): Result<AckFrame> {
        val ackCmd = (fields["ack"] as? JsonToken.Str)?.value?.takeIf { it.isNotEmpty() }
            ?: return Result.failure(IllegalArgumentException("Missing 'ack'"))
        val ok = (fields["ok"] as? JsonToken.Bool)?.value
            ?: return Result.failure(IllegalArgumentException("Missing 'ok'"))
        val ts = (fields["ts"] as? JsonToken.Number)?.takeIf { !it.isDecimal && it.value >= 0.0 }?.value?.toLong()
            ?: return Result.failure(IllegalArgumentException("Missing or invalid 'ts'"))

        fun optFloat(k: String) = (fields[k] as? JsonToken.Number)?.value?.toFloat()?.takeIf { it.isFinite() }
        fun optLong(k: String) = (fields[k] as? JsonToken.Number)?.takeIf { !it.isDecimal }?.value?.toLong()
        fun optInt(k: String) = optLong(k)?.toInt()
        fun optBool(k: String) = (fields[k] as? JsonToken.Bool)?.value
        fun optStr(k: String) = (fields[k] as? JsonToken.Str)?.value

        return Result.success(
            AckFrame(
                command = ackCmd,
                ok = ok,
                error = optStr("err"),
                firmwareVersion = optStr("fw"),
                calibrated = optBool("cal"),
                partition = optStr("part"),
                scaleFactor = optFloat("scale"),
                zeroOffset = optLong("zero"),
                tempOffsetCelsius = optFloat("t_off"),
                hx711Ready = optBool("hx711"),
                rawAdc = optLong("raw"),
                tempOk = optBool("temp_ok"),
                rateHz = optInt("rate_hz")?.takeIf { it > 0 },
                heapFreeBytes = optLong("heap_free")?.takeIf { it >= 0L },
                uptimeSeconds = optLong("uptime_s")?.takeIf { it >= 0L },
                nvsStatus = optStr("nvs"),
                calFlags = optInt("cal_flags"),
                calCount = optInt("cal_cnt"),
                loadCellType = optInt("lc_type"),
                filterPreset = optInt("flt"),
                capacityGrams = optFloat("cap_g"),
                readabilityGrams = optFloat("res_g"),
                aztBandGrams = optFloat("azt_g"),
                zeroDeadbandGrams = optFloat("dz_g"),
                thermalDriftCoeff = optFloat("k_temp"),
                tempCalRef = optFloat("t_ref"),
                overloadPct = optFloat("ovl_pct"),
                ratedMvPerV = optFloat("mv_v"),
                refMassGrams = optFloat("ref_g"),
                spsHz = optFloat("sps"),
                noiseRmsGrams = optFloat("rms_g"),
                p2pAdc = optLong("p2p"),
                overload = optBool("ovl"),
                saturated = optBool("sat"),
                action = optStr("act"),
                deviceName = optStr("name"),
                hasButton = optBool("btn"),
                timestampMs = ts,
            )
        )
    }

    private sealed interface JsonToken {
        data class Str(val value: String) : JsonToken
        data class Number(val value: Double, val isDecimal: Boolean) : JsonToken
        data class Bool(val value: Boolean) : JsonToken
        data object Null : JsonToken
    }

    private fun parseFlatJsonObject(raw: String): Result<Map<String, JsonToken>> {
        val text = raw.trim()
        if (!text.startsWith("{") || !text.endsWith("}")) {
            return Result.failure(IllegalArgumentException("Not a JSON object"))
        }
        val map = LinkedHashMap<String, JsonToken>(16)
        var i = 1
        val end = text.length - 1

        fun skipWs() {
            while (i < end && text[i].isWhitespace()) i++
        }

        fun readString(): String? {
            if (i >= end || text[i] != '"') return null
            i++
            val sb = StringBuilder()
            while (i < end) {
                val ch = text[i++]
                if (ch == '"') return sb.toString()
                if (ch == '\\') {
                    if (i >= end) return null
                    val esc = text[i++]
                    sb.append(
                        when (esc) {
                            '"', '\\', '/' -> esc
                            'n' -> '\n'
                            'r' -> '\r'
                            't' -> '\t'
                            else -> return null
                        }
                    )
                } else {
                    sb.append(ch)
                }
            }
            return null
        }

        while (i < end) {
            skipWs()
            if (i >= end) break
            val key = readString() ?: return Result.failure(IllegalArgumentException("Invalid JSON key"))
            skipWs()
            if (i >= end || text[i] != ':') return Result.failure(IllegalArgumentException("Expected ':'"))
            i++
            skipWs()
            if (i >= end) return Result.failure(IllegalArgumentException("Unexpected end after ':'"))

            val token: JsonToken = when {
                text[i] == '"' -> JsonToken.Str(readString() ?: return Result.failure(IllegalArgumentException("Invalid string")))
                text.startsWith("null", i) -> {
                    i += 4
                    JsonToken.Null
                }
                text.startsWith("true", i) -> {
                    i += 4
                    JsonToken.Bool(true)
                }
                text.startsWith("false", i) -> {
                    i += 5
                    JsonToken.Bool(false)
                }
                else -> {
                    val startNum = i
                    while (i < end && text[i] != ',' && !text[i].isWhitespace()) i++
                    val numStr = text.substring(startNum, i)
                    val parsed = numStr.toDoubleOrNull()
                        ?: return Result.failure(IllegalArgumentException("Invalid number: $numStr"))
                    JsonToken.Number(parsed, isDecimal = numStr.contains('.') || numStr.contains('e', ignoreCase = true))
                }
            }

            map[key] = token
            skipWs()
            if (i < end) {
                if (text[i] == ',') i++ else return Result.failure(IllegalArgumentException("Expected ','"))
            }
        }
        return Result.success(map)
    }
}
