package com.scalemind.ai

import android.app.Application
import com.scalemind.core.ai.security.AgentCredentialStore
import com.scalemind.core.ai.session.AgentSessionController
import com.scalemind.core.data.ScaleMindDatabase
import com.scalemind.core.data.entity.AgentMessageEntity
import com.scalemind.core.scalelink.transport.ScaleTransportManager
import com.scalemind.core.ui.settings.ScaleSettingsStore
import org.conscrypt.Conscrypt
import java.security.Security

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
        )
    }

    override fun onCreate() {
        super.onCreate()
        // Enable TLS 1.3 via Conscrypt on Android 6.0-9 (API 23-28)
        runCatching { Security.insertProviderAt(Conscrypt.newProvider(), 1) }
    }
}
