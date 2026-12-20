package com.scalemind.ai

import android.app.Application
import com.scalemind.core.ai.contract.AgentEmotion
import com.scalemind.core.ai.contract.TranscriptEntry
import com.scalemind.core.ai.memory.AgentContextBuilder
import com.scalemind.core.ai.memory.MemoryItem
import com.scalemind.core.ai.memory.NoteItem
import com.scalemind.core.ai.memory.PatternItem
import com.scalemind.core.ai.memory.PatternLearnerEngine
import com.scalemind.core.ai.security.AgentCredentialStore
import com.scalemind.core.ai.session.AgentSessionController
import com.scalemind.core.data.ScaleMindDatabase
import com.scalemind.core.data.entity.AgentMemoryEntity
import com.scalemind.core.data.entity.AgentMessageEntity
import com.scalemind.core.data.entity.AgentNoteEntity
import com.scalemind.core.data.entity.ScalePatternEntity
import com.scalemind.core.scalelink.transport.ScaleTransportManager
import com.scalemind.core.ui.i18n.DynamicLocaleManager
import com.scalemind.core.ui.settings.ScaleSettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.conscrypt.Conscrypt
import java.security.Security
import java.util.Calendar

class ScaleMindApplication : Application() {
    val database: ScaleMindDatabase by lazy { ScaleMindDatabase.getInstance(applicationContext) }
    val transport: ScaleTransportManager by lazy { ScaleTransportManager(applicationContext) }
    val settingsStore: ScaleSettingsStore by lazy { ScaleSettingsStore(applicationContext) }
    val credentialStore: AgentCredentialStore by lazy { AgentCredentialStore(applicationContext) }

    val agentController: AgentSessionController by lazy {
        AgentSessionController(
            context = applicationContext,
            onPersistMessage = { entry ->
                database.agentMessageDao().insert(
                    AgentMessageEntity(
                        sessionId = "default",
                        role = entry.role.name,
                        text = entry.text,
                        emotion = entry.emotion.wireName,
                        timestampMs = entry.timestampMs,
                    ),
                )
            },
            contextProvider = { buildLiveAgentContext() },
        )
    }

    override fun onCreate() {
        super.onCreate()
        // Enable TLS 1.3 via Conscrypt on Android 6.0-9 (API 23-28)
        runCatching { Security.insertProviderAt(Conscrypt.newProvider(), 1) }
    }

    suspend fun buildLiveAgentContext(): String = withContext(Dispatchers.IO) {
        val lang = DynamicLocaleManager.activeLanguageTag()
        val memories = database.agentMemoryDao().getTopForContext(10).map { it.toDomain() }
        val patterns = database.scalePatternDao().getTopPatterns(minSamples = 2, limit = 6).map { it.toDomain() }
        val notes = database.agentNoteDao().getPinnedOrRecent(4).map { it.toDomain() }
        val recentMsgs = database.agentMessageDao().getRecent(8).map { it.toTranscript() }
        AgentContextBuilder.buildPromptBlock(
            languageTag = lang,
            memories = memories,
            patterns = patterns,
            notes = notes,
            recentMessages = recentMsgs,
        )
    }

    suspend fun loadHydratedTranscript(limit: Int = 50): List<TranscriptEntry> = withContext(Dispatchers.IO) {
        database.agentMessageDao().getRecent(limit).map { it.toTranscript() }
    }

    suspend fun recordPatternObservation(
        domain: String,
        label: String,
        weightGrams: Float? = null,
        tempCelsius: Float? = null,
        unitSymbol: String? = null,
    ) = withContext(Dispatchers.IO) {
        val normKey = PatternLearnerEngine.normalizeKey("${domain.lowercase()}:$label")
        val existing = database.scalePatternDao().getByKey(normKey)?.toDomain()
        val existingMem = database.agentMemoryDao().getByKey("pattern:$normKey")?.toDomain()
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val result = PatternLearnerEngine.applyObservation(
            existing = existing,
            obs = PatternLearnerEngine.Observation(
                patternKey = normKey,
                domain = domain,
                label = label,
                weightGrams = weightGrams,
                tempCelsius = tempCelsius,
                unitSymbol = unitSymbol,
                hourOfDay = hour,
            ),
            existingMemory = existingMem,
            languageTag = DynamicLocaleManager.activeLanguageTag(),
        )
        database.scalePatternDao().upsert(result.updatedPattern.toEntity())
        result.promotedMemory?.let { mem ->
            database.agentMemoryDao().upsert(mem.toEntity())
        }
    }
}

fun AgentMemoryEntity.toDomain(): MemoryItem = MemoryItem(
    id = id,
    key = key,
    category = category,
    content = content,
    confidence = confidence,
    source = source,
    hitCount = hitCount,
    pinned = pinned,
    updatedAtMs = updatedAtMs,
)

fun MemoryItem.toEntity(): AgentMemoryEntity = AgentMemoryEntity(
    id = id,
    key = key,
    category = category,
    content = content,
    confidence = confidence,
    source = source,
    hitCount = hitCount,
    pinned = pinned,
    updatedAtMs = updatedAtMs,
)

fun AgentNoteEntity.toDomain(): NoteItem = NoteItem(
    id = id,
    title = title,
    body = body,
    category = category,
    weightGrams = weightGrams,
    tempCelsius = tempCelsius,
    pinned = pinned,
    createdAtMs = createdAtMs,
    updatedAtMs = updatedAtMs,
)

fun ScalePatternEntity.toDomain(): PatternItem = PatternItem(
    id = id,
    patternKey = patternKey,
    domain = domain,
    label = label,
    typicalWeightGrams = typicalWeightGrams,
    typicalTempC = typicalTempC,
    typicalUnit = typicalUnit,
    typicalHourOfDay = typicalHourOfDay,
    sampleCount = sampleCount,
    lastSeenMs = lastSeenMs,
)

fun PatternItem.toEntity(): ScalePatternEntity = ScalePatternEntity(
    id = id,
    patternKey = patternKey,
    domain = domain,
    label = label,
    typicalWeightGrams = typicalWeightGrams,
    typicalTempC = typicalTempC,
    typicalUnit = typicalUnit,
    typicalHourOfDay = typicalHourOfDay,
    sampleCount = sampleCount,
    lastSeenMs = lastSeenMs,
)

fun AgentMessageEntity.toTranscript(): TranscriptEntry = TranscriptEntry(
    id = id,
    role = runCatching { TranscriptEntry.Role.valueOf(role) }.getOrDefault(TranscriptEntry.Role.SYSTEM),
    text = text,
    emotion = AgentEmotion.fromWire(emotion),
    timestampMs = timestampMs,
)
