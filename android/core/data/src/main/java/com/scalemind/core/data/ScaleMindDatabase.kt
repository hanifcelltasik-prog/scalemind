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
import com.scalemind.core.data.dao.BaristaBeanDao
import com.scalemind.core.data.dao.BaristaRecipeDao
import com.scalemind.core.data.dao.BaristaSessionDao
import com.scalemind.core.data.dao.ContainerProfileDao
import com.scalemind.core.data.dao.ItemPriceDao
import com.scalemind.core.data.dao.MeasurementLogDao
import com.scalemind.core.data.dao.OfflineTrainingDao
import com.scalemind.core.data.dao.PresetSkillDao
import com.scalemind.core.data.dao.RecipeSessionDao
import com.scalemind.core.data.dao.ScalePatternDao
import com.scalemind.core.data.entity.AgentMemoryEntity
import com.scalemind.core.data.entity.AgentMessageEntity
import com.scalemind.core.data.entity.AgentNoteEntity
import com.scalemind.core.data.entity.BaristaBeanEntity
import com.scalemind.core.data.entity.BaristaRecipeEntity
import com.scalemind.core.data.entity.BaristaRecipeStepEntity
import com.scalemind.core.data.entity.BaristaSessionEntity
import com.scalemind.core.data.entity.BaristaTelemetryPointEntity
import com.scalemind.core.data.entity.ContainerProfileEntity
import com.scalemind.core.data.entity.ItemPriceEntity
import com.scalemind.core.data.entity.MeasurementLogEntity
import com.scalemind.core.data.entity.OfflineTrainingExampleEntity
import com.scalemind.core.data.entity.PresetSkillEntity
import com.scalemind.core.data.entity.RecipeSessionStateEntity
import com.scalemind.core.data.entity.ScalePatternEntity
import com.scalemind.core.data.seed.BaristaRecipeSeeder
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
        ItemPriceEntity::class,
        ContainerProfileEntity::class,
        OfflineTrainingExampleEntity::class,
        RecipeSessionStateEntity::class,
        BaristaRecipeEntity::class,
        BaristaRecipeStepEntity::class,
        BaristaSessionEntity::class,
        BaristaTelemetryPointEntity::class,
        BaristaBeanEntity::class,
    ],
    version = 6,
    exportSchema = true,
)
abstract class ScaleMindDatabase : RoomDatabase() {
    abstract fun agentMessageDao(): AgentMessageDao
    abstract fun measurementLogDao(): MeasurementLogDao
    abstract fun presetSkillDao(): PresetSkillDao
    abstract fun agentMemoryDao(): AgentMemoryDao
    abstract fun agentNoteDao(): AgentNoteDao
    abstract fun scalePatternDao(): ScalePatternDao
    abstract fun itemPriceDao(): ItemPriceDao
    abstract fun containerProfileDao(): ContainerProfileDao
    abstract fun offlineTrainingDao(): OfflineTrainingDao
    abstract fun recipeSessionDao(): RecipeSessionDao
    abstract fun baristaRecipeDao(): BaristaRecipeDao
    abstract fun baristaSessionDao(): BaristaSessionDao
    abstract fun baristaBeanDao(): BaristaBeanDao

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

        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `item_prices` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `itemKey` TEXT NOT NULL,
                        `displayName` TEXT NOT NULL,
                        `aliasesCsv` TEXT NOT NULL,
                        `pricePerBaseUnit` INTEGER NOT NULL,
                        `baseUnitGrams` REAL NOT NULL,
                        `baseUnitLabel` TEXT NOT NULL,
                        `currency` TEXT NOT NULL,
                        `typicalUnitWeightG` REAL,
                        `useCount` INTEGER NOT NULL,
                        `updatedAtMs` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_item_prices_itemKey` ON `item_prices` (`itemKey`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_item_prices_useCount` ON `item_prices` (`useCount`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_item_prices_updatedAtMs` ON `item_prices` (`updatedAtMs`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `container_profiles` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `containerKey` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `tareWeightGrams` REAL NOT NULL,
                        `toleranceGrams` REAL NOT NULL,
                        `autoTareEnabled` INTEGER NOT NULL,
                        `useCount` INTEGER NOT NULL,
                        `lastUsedMs` INTEGER NOT NULL,
                        `source` TEXT NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_container_profiles_containerKey` ON `container_profiles` (`containerKey`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_container_profiles_tareWeightGrams` ON `container_profiles` (`tareWeightGrams`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_container_profiles_useCount` ON `container_profiles` (`useCount`)")
            }
        }

        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `offline_training_examples` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `text` TEXT NOT NULL,
                        `normalizedText` TEXT NOT NULL,
                        `intentName` TEXT NOT NULL,
                        `languageTag` TEXT NOT NULL,
                        `source` TEXT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_offline_training_examples_normalizedText_languageTag` ON `offline_training_examples` (`normalizedText`, `languageTag`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_offline_training_examples_intentName` ON `offline_training_examples` (`intentName`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_offline_training_examples_source` ON `offline_training_examples` (`source`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `recipe_sessions` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `noteId` INTEGER,
                        `title` TEXT NOT NULL,
                        `stepsJson` TEXT NOT NULL,
                        `currentStepIndex` INTEGER NOT NULL,
                        `scaleFactor` REAL NOT NULL,
                        `status` TEXT NOT NULL,
                        `actualLogJson` TEXT NOT NULL,
                        `startedAtMs` INTEGER NOT NULL,
                        `updatedAtMs` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_recipe_sessions_status` ON `recipe_sessions` (`status`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_recipe_sessions_updatedAtMs` ON `recipe_sessions` (`updatedAtMs`)")
            }
        }

        val MIGRATION_4_5: Migration = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `barista_recipes` (
                        `id` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `author` TEXT NOT NULL,
                        `method` TEXT NOT NULL,
                        `coffeeWeightGrams` REAL NOT NULL,
                        `targetWaterGrams` REAL NOT NULL,
                        `targetRatio` REAL NOT NULL,
                        `targetTimeSeconds` INTEGER NOT NULL,
                        `grinderModel` TEXT,
                        `grinderClicks` REAL,
                        `waterTempCelsius` REAL,
                        `isFavorite` INTEGER NOT NULL,
                        `isBuiltIn` INTEGER NOT NULL,
                        `createdAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `barista_recipe_steps` (
                        `id` TEXT NOT NULL,
                        `recipeId` TEXT NOT NULL,
                        `stepOrder` INTEGER NOT NULL,
                        `title` TEXT NOT NULL,
                        `targetCumulativeGrams` REAL NOT NULL,
                        `startTimeSeconds` INTEGER NOT NULL,
                        `durationSeconds` INTEGER NOT NULL,
                        `instruction` TEXT NOT NULL,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`recipeId`) REFERENCES `barista_recipes`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_barista_recipe_steps_recipeId` ON `barista_recipe_steps` (`recipeId`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `barista_brew_sessions` (
                        `id` TEXT NOT NULL,
                        `recipeId` TEXT,
                        `brewMode` TEXT NOT NULL,
                        `beanName` TEXT NOT NULL,
                        `beanOrigin` TEXT,
                        `beanRoastLevel` TEXT,
                        `grinderModel` TEXT,
                        `grinderClicks` REAL,
                        `waterTempCelsius` REAL,
                        `actualCoffeeGrams` REAL NOT NULL,
                        `actualWaterGrams` REAL NOT NULL,
                        `durationSeconds` INTEGER NOT NULL,
                        `peakFlowGs` REAL NOT NULL,
                        `finalRatio` REAL NOT NULL,
                        `overallRating` REAL NOT NULL,
                        `ratingAcidity` REAL NOT NULL,
                        `ratingSweetness` REAL NOT NULL,
                        `ratingBody` REAL NOT NULL,
                        `ratingBitterness` REAL NOT NULL,
                        `ratingClarity` REAL NOT NULL,
                        `flavorTagsJson` TEXT NOT NULL,
                        `tastingNotes` TEXT NOT NULL,
                        `brewedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`recipeId`) REFERENCES `barista_recipes`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_barista_brew_sessions_brewedAtMs` ON `barista_brew_sessions` (`brewedAtMs`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_barista_brew_sessions_recipeId` ON `barista_brew_sessions` (`recipeId`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `barista_telemetry_points` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `sessionId` TEXT NOT NULL,
                        `timestampMs` INTEGER NOT NULL,
                        `weightGrams` REAL NOT NULL,
                        `flowRateGs` REAL NOT NULL,
                        `temperatureCelsius` REAL,
                        FOREIGN KEY(`sessionId`) REFERENCES `barista_brew_sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_barista_telemetry_points_sessionId_timestampMs` ON `barista_telemetry_points` (`sessionId`, `timestampMs`)")
            }
        }

        val MIGRATION_5_6: Migration = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `barista_beans` (
                        `id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `origin` TEXT NOT NULL,
                        `roastLevel` TEXT NOT NULL,
                        `roastDateMs` INTEGER NOT NULL,
                        `totalWeightG` REAL NOT NULL,
                        `remainingWeightG` REAL NOT NULL,
                        `storageMethod` TEXT NOT NULL,
                        `flavorNotes` TEXT NOT NULL,
                        `updatedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_barista_beans_roastDateMs` ON `barista_beans` (`roastDateMs`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_barista_beans_updatedAtMs` ON `barista_beans` (`updatedAtMs`)")
            }
        }

        fun getInstance(context: Context): ScaleMindDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    ScaleMindDatabase::class.java,
                    "scalemind_ai.db",
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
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
                BaristaRecipeSeeder.ensureSeeded(db.baristaRecipeDao())
            }
        }
    }
}
