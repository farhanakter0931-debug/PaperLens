package com.paperlens.app

import com.google.firebase.Firebase
import com.google.firebase.appcheck.appCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory

/**
 * Debug build App Check initializer. Check Logcat for the generated debug token
 * and register it in Firebase Console -> App Check -> Apps -> Manage debug tokens.
 */
object AppCheckInitializer {
    fun install() {
        Firebase.appCheck.installAppCheckProviderFactory(
            DebugAppCheckProviderFactory.getInstance()
        )
    }
}
