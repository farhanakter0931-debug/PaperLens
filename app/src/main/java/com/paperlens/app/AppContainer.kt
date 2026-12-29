package com.paperlens.app

import android.content.Context
import com.paperlens.app.data.ai.FirebaseAiClient
import com.paperlens.app.data.ai.GeminiApiClient
import com.paperlens.app.data.ai.PaperAiService
import com.paperlens.app.data.storage.PaperStore
import com.paperlens.app.data.storage.SettingsRepository

class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    val settingsRepository = SettingsRepository(appContext)
    val paperStore = PaperStore(appContext)
    val firebaseAiClient = FirebaseAiClient()
    val geminiClient = GeminiApiClient()
    val aiService = PaperAiService(firebaseAiClient, geminiClient)
}
