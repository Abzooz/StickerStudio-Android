package com.abzooz.stickerstudio

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import java.io.File

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val incomingPath = extractIncomingJsonPath(intent)

        setContent {
            AppNavigation(
                openedStickerPath = incomingPath,
                onFinishApp = { finish() }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val incomingPath = extractIncomingJsonPath(intent)
        setContent {
            AppNavigation(
                openedStickerPath = incomingPath,
                onFinishApp = { finish() }
            )
        }
    }

    private fun extractIncomingJsonPath(intent: Intent?): String? {
        val uri: Uri = intent?.data ?: intent?.getParcelableExtra(Intent.EXTRA_STREAM) ?: return null
        return try {
            val name = "external_sticker.json"
            val tempFile = File(cacheDir, name)
            contentResolver.openInputStream(uri)?.use { input ->
                tempFile.outputStream().use { output -> input.copyTo(output) }
            }
            tempFile.absolutePath
        } catch (_: Exception) {
            null
        }
    }
}
