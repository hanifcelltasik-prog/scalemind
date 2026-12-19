package com.scalemind.core.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.scalemind.core.data.dao.AgentMessageDao
import com.scalemind.core.data.dao.MeasurementLogDao
import com.scalemind.core.data.dao.PresetSkillDao
import com.scalemind.core.data.entity.AgentMessageEntity
import com.scalemind.core.data.entity.MeasurementLogEntity
import com.scalemind.core.data.entity.PresetSkillEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

@Database(
    entities = [
        AgentMessageEntity::class,
        MeasurementLogEntity::class,
        PresetSkillEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class ScaleMindDatabase : RoomDatabase() {
    abstract fun agentMessageDao(): AgentMessageDao
    abstract fun measurementLogDao(): MeasurementLogDao
    abstract fun presetSkillDao(): PresetSkillDao

    companion object {
        @Volatile
        private var INSTANCE: ScaleMindDatabase? = null

        fun getInstance(context: Context): ScaleMindDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    ScaleMindDatabase::class.java,
                    "scalemind_ai.db",
                ).build().also { db ->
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
