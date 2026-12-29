package com.paperlens.app

import android.app.Application
import com.google.firebase.FirebaseApp
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

class PaperLensApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        PDFBoxResourceLoader.init(applicationContext)

        // Initialize Firebase + App Check only when google-services.json is linked
        if (BuildConfig.FIREBASE_CONFIGURED) {
            try {
                if (FirebaseApp.getApps(this).isEmpty()) {
                    FirebaseApp.initializeApp(this)
                }
                AppCheckInitializer.install()
            } catch (_: Exception) {
                // Keep app usable with Direct Gemini API Key fallback
            }
        }

        container = AppContainer(this)
    }
}
