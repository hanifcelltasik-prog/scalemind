package com.scalemind.core.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.scalemind.core.data.dao.AgentMemoryDao
import com.scalemind.core.data.dao.AgentMessageDao
import com.scalemind.core.data.dao.AgentNoteDao
import com.scalemind.core.data.dao.MeasurementLogDao
import com.scalemind.core.data.dao.PresetSkillDao
import com.scalemind.core.data.dao.ScalePatternDao
import com.scalemind.core.data.entity.AgentMemoryEntity
import com.scalemind.core.data.entity.AgentMessageEntity
import com.scalemind.core.data.entity.AgentNoteEntity
import com.scalemind.core.data.entity.MeasurementLogEntity
import com.scalemind.core.data.entity.PresetSkillEntity
import com.scalemind.core.data.entity.ScalePatternEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

@Database(
    entities = [
        AgentMessageEntity::class,
        MeasurementLogEntity::class,
        PresetSkillEntity::class,
        AgentMemoryEntity::class,
        AgentNoteEntity::class,
        ScalePatternEntity::class,
    ],
    version = 2,
    exportSchema = true,
)
abstract class ScaleMindDatabase : RoomDatabase() {
    abstract fun agentMessageDao(): AgentMessageDao
    abstract fun measurementLogDao(): MeasurementLogDao
    abstract fun presetSkillDao(): PresetSkillDao
    abstract fun agentMemoryDao(): AgentMemoryDao
    abstract fun agentNoteDao(): AgentNoteDao
    abstract fun scalePatternDao(): ScalePatternDao

    companion object {
        @Volatile
        private var INSTANCE: ScaleMindDatabase? = null

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `agent_memories` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `key` TEXT NOT NULL,
                        `category` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `confidence` REAL NOT NULL,
                        `source` TEXT NOT NULL,
                        `hitCount` INTEGER NOT NULL,
                        `pinned` INTEGER NOT NULL,
                        `updatedAtMs` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_agent_memories_key` ON `agent_memories` (`key`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_agent_memories_category` ON `agent_memories` (`category`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_agent_memories_pinned` ON `agent_memories` (`pinned`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `agent_notes` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `title` TEXT NOT NULL,
                        `body` TEXT NOT NULL,
                        `category` TEXT NOT NULL,
                        `weightGrams` REAL,
                        `tempCelsius` REAL,
                        `pinned` INTEGER NOT NULL,
                        `createdAtMs` INTEGER NOT NULL,
                        `updatedAtMs` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_agent_notes_updatedAtMs` ON `agent_notes` (`updatedAtMs`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_agent_notes_category` ON `agent_notes` (`category`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_agent_notes_pinned` ON `agent_notes` (`pinned`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `scale_patterns` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `patternKey` TEXT NOT NULL,
                        `domain` TEXT NOT NULL,
                        `label` TEXT NOT NULL,
                        `typicalWeightGrams` REAL,
                        `typicalTempC` REAL,
                        `typicalUnit` TEXT,
                        `typicalHourOfDay` INTEGER,
                        `sampleCount` INTEGER NOT NULL,
                        `lastSeenMs` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_scale_patterns_patternKey` ON `scale_patterns` (`patternKey`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_scale_patterns_domain` ON `scale_patterns` (`domain`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_scale_patterns_sampleCount` ON `scale_patterns` (`sampleCount`)")
            }
        }

        fun getInstance(context: Context): ScaleMindDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    ScaleMindDatabase::class.java,
                    "scalemind_ai.db",
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { db ->
                        INSTANCE = db
                        seedBuiltIns(db)
                    }
            }

        private fun seedBuiltIns(db: ScaleMindDatabase) {
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                val existing = db.presetSkillDao().getByDomain("BARISTA")
                if (existing.isEmpty()) {
                    val now = System.currentTimeMillis()
                    db.presetSkillDao().upsertAll(
                        listOf(
                            PresetSkillEntity(
                                id = "v60-1-15",
                                domain = "BARISTA",
                                title = "V60 Pour-Over 1:15",
                                payloadJson = "{\"coffee_g\":15,\"water_g\":225,\"ratio\":15,\"bloom_g\":45,\"temp_c\":92}",
                                isBuiltIn = true,
                                updatedAtMs = now,
                            ),
                            PresetSkillEntity(
                                id = "sourdough-68",
                                domain = "CULINARY",
                                title = "Artisan Sourdough 68%",
                                payloadJson = "{\"water_pct\":68,\"salt_pct\":2.0,\"yeast_pct\":1.2,\"flour_ref_g\":500}",
                                isBuiltIn = true,
                                updatedAtMs = now,
                            ),
                            PresetSkillEntity(
                                id = "epoxy-2-1",
                                domain = "RESIN",
                                title = "Epoxy Clear 2:1",
                                payloadJson = "{\"part_a_ratio\":2,\"part_b_ratio\":1,\"max_temp_c\":60}",
                                isBuiltIn = true,
                                updatedAtMs = now,
                            ),
                        ),
                    )
                }
            }
        }
    }
}
