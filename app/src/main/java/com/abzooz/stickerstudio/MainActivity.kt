package com.abzooz.stickerstudio

import android.Manifest
import android.app.ActivityManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

class MainActivity : ComponentActivity() {
    companion object {
        val incomingStickerTrigger = MutableStateFlow<Pair<String, Long>?>(null)
    }

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        // إصلاح عرض الأيقونة في شاشة التطبيقات الأخيرة لأندرويد 10
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            try {
                val iconBmp = BitmapFactory.decodeResource(resources, R.mipmap.ic_launcher)
                if (iconBmp != null) {
                    setTaskDescription(ActivityManager.TaskDescription("Sticker Studio", iconBmp))
                }
            } catch (_: Exception) {}
        }

        enableImmersiveMode()
        requestNeededPermissions()
        handleIncoming(intent)
        setContent { AppNavigation(onFinishApp = { finish() }) }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enableImmersiveMode()
    }

    private fun enableImmersiveMode() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncoming(intent)
    }

    private fun handleIncoming(intent: Intent?) {
        val path = extractIncomingJsonPath(intent) ?: return
        incomingStickerTrigger.value = path to System.currentTimeMillis()
    }

    private fun requestNeededPermissions() {
        val perms = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 33) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            perms.add(Manifest.permission.READ_EXTERNAL_STORAGE)
            perms.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        val missing = perms.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) permLauncher.launch(missing.toTypedArray())

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            try { startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))) }
            catch (_: Exception) { try { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) } catch (_: Exception) {} }
        }
    }

    @Suppress("DEPRECATION")
    private fun extractIncomingJsonPath(intent: Intent?): String? {
        if (intent == null) return null
        val uri: Uri = intent.data
            ?: (if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else intent.getParcelableExtra(Intent.EXTRA_STREAM))
            ?: return null
        return try {
            cacheDir.listFiles { f -> f.name.startsWith("incoming_sticker_") }?.forEach { it.delete() }
            val temp = File(cacheDir, "incoming_sticker_${System.currentTimeMillis()}.json")
            contentResolver.openInputStream(uri)?.use { inp -> temp.outputStream().use { out -> inp.copyTo(out) } }
            temp.absolutePath
        } catch (_: Exception) { null }
    }
}