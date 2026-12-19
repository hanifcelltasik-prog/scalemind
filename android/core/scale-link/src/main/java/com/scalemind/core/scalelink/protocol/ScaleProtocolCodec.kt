package com.scalemind.core.scalelink.protocol

import java.util.Locale

data class TelemetryFrame(
    val weightGrams: Float,
    val temperatureCelsius: Float?,
    val isStable: Boolean,
    val timestampMs: Long,
    val checksumHex: String,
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

        return Result.success(
            TelemetryFrame(
                weightGrams = w,
                temperatureCelsius = t,
                isStable = stLong == 1L,
                timestampMs = ts,
                checksumHex = cs,
            )
        )
    }

    private fun parseAckFields(fields: Map<String, JsonToken>): Result<AckFrame> {
        val ackCmd = (fields["ack"] as? JsonToken.Str)?.value?.takeIf { it.isNotEmpty() }
            ?: return Result.failure(IllegalArgumentException("Missing 'ack'"))
        val ok = (fields["ok"] as? JsonToken.Bool)?.value
            ?: return Result.failure(IllegalArgumentException("Missing 'ok'"))
        val err = (fields["err"] as? JsonToken.Str)?.value
        val fw = (fields["fw"] as? JsonToken.Str)?.value
        val cal = (fields["cal"] as? JsonToken.Bool)?.value
        val part = (fields["part"] as? JsonToken.Str)?.value
        val scale = (fields["scale"] as? JsonToken.Number)?.value?.toFloat()?.takeIf { it.isFinite() }
        val zero = (fields["zero"] as? JsonToken.Number)?.takeIf { !it.isDecimal }?.value?.toLong()
        val tOff = (fields["t_off"] as? JsonToken.Number)?.value?.toFloat()?.takeIf { it.isFinite() }
        val hx711 = (fields["hx711"] as? JsonToken.Bool)?.value
        val rawAdc = (fields["raw"] as? JsonToken.Number)?.takeIf { !it.isDecimal }?.value?.toLong()
        val tempOk = (fields["temp_ok"] as? JsonToken.Bool)?.value
        val rateHz = (fields["rate_hz"] as? JsonToken.Number)?.takeIf { !it.isDecimal && it.value > 0.0 }?.value?.toInt()
        val heapFree = (fields["heap_free"] as? JsonToken.Number)?.takeIf { !it.isDecimal && it.value >= 0.0 }?.value?.toLong()
        val uptimeS = (fields["uptime_s"] as? JsonToken.Number)?.takeIf { !it.isDecimal && it.value >= 0.0 }?.value?.toLong()
        val ts = (fields["ts"] as? JsonToken.Number)?.takeIf { !it.isDecimal && it.value >= 0.0 }?.value?.toLong()
            ?: return Result.failure(IllegalArgumentException("Missing or invalid 'ts'"))

        return Result.success(
            AckFrame(
                command = ackCmd,
                ok = ok,
                error = err,
                firmwareVersion = fw,
                calibrated = cal,
                partition = part,
                scaleFactor = scale,
                zeroOffset = zero,
                tempOffsetCelsius = tOff,
                hx711Ready = hx711,
                rawAdc = rawAdc,
                tempOk = tempOk,
                rateHz = rateHz,
                heapFreeBytes = heapFree,
                uptimeSeconds = uptimeS,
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
        val map = LinkedHashMap<String, JsonToken>(8)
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
