package com.paperlens.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.paperlens.app.ui.navigation.PaperLensNavGraph
import com.paperlens.app.ui.theme.PaperLensTheme

class MainActivity : ComponentActivity() {

    private var incomingPdfUri by mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        incomingPdfUri = extractPdfUri(intent)

        val appContainer = (application as PaperLensApp).container

        setContent {
            PaperLensTheme {
                PaperLensNavGraph(
                    container = appContainer,
                    incomingPdfUri = incomingPdfUri,
                    onIncomingPdfHandled = { incomingPdfUri = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractPdfUri(intent)?.let { uri ->
            incomingPdfUri = uri
        }
    }

    private fun extractPdfUri(intent: Intent?): Uri? {
        if (intent?.action == Intent.ACTION_VIEW) {
            val data = intent.data
            if (data != null && (intent.type == "application/pdf" || data.toString().lowercase().endsWith(".pdf"))) {
                return data
            }
        }
        return null
    }
}
