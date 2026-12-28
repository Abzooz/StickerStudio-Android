package com.abzooz.stickerstudio

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections
import java.util.concurrent.Executors
import java.util.zip.GZIPInputStream

data class DownloadProgressState(
    val packName: String = "",
    val progress: Int = 0,
    val isRunning: Boolean = false,
    val dlOk: Int = 0,
    val dlFail: Int = 0,
    val cvOk: Int = 0,
    val cvFail: Int = 0,
    val dlLog: List<Pair<String, Boolean>> = emptyList(),
    val cvLog: List<Pair<String, Boolean>> = emptyList()
)

class TelegramDownloadService : Service() {

    private val job = SupervisorJob()
    private val scope = CoroutineScope(Dispatchers.IO + job)
    private val channelId = "sticker_download_channel"
    private val notifId = 1001

    companion object {
        val progressState = MutableStateFlow(DownloadProgressState())
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val link = intent?.getStringExtra("link") ?: return START_NOT_STICKY
        val token = intent.getStringExtra("token") ?: return START_NOT_STICKY
        val destDirPath = intent.getStringExtra("destDir") ?: return START_NOT_STICKY
        val saveJson = intent.getBooleanExtra("saveJson", true)
        val saveOriginal = intent.getBooleanExtra("saveOriginal", false)

        startForeground(notifId, buildNotification("جاري تهيئة التحميل...", 0))

        scope.launch {
            processPack(link, token, destDirPath, saveJson, saveOriginal)
        }
        return START_NOT_STICKY
    }

    private suspend fun processPack(
        link: String, token: String, destDirPath: String, saveJson: Boolean, saveOriginal: Boolean
    ) {
        val packName = link.trim().split("/").filter { it.isNotBlank() }.lastOrNull() ?: "telegram_pack"
        val destDir = File(destDirPath, packName).apply { mkdirs() }

        try {
            val infoUrl = "https://api.telegram.org/bot$token/getStickerSet?name=$packName"
            val responseText = httpGet(infoUrl)
            val packJson = JSONObject(responseText).getJSONObject("result")
            val stickers = packJson.getJSONArray("stickers")
            val total = stickers.length()

            val downloadedFiles = Collections.synchronizedList(mutableListOf<Pair<String, File>>())
            val dlLogList = mutableListOf<Pair<String, Boolean>>()
            val cvLogList = mutableListOf<Pair<String, Boolean>>()
            var dlOk = 0; var dlFail = 0; var cvOk = 0; var cvFail = 0

            progressState.value = DownloadProgressState(packName = packName, isRunning = true)

            val downloadPool = Executors.newFixedThreadPool(5)
            val conversionPool = Executors.newFixedThreadPool(4)

            for (i in 0 until total step 5) {
                val end = minOf(i + 5, total)
                val batchJobs = (i until end).map { index ->
                    downloadPool.submit<Pair<String, File>?> {
                        try {
                            val st = stickers.getJSONObject(index)
                            val fileId = st.getString("file_id")
                            val uniqueId = st.optString("file_unique_id", "sticker_$index")
                            val getFileUrl = "https://api.telegram.org/bot$token/getFile?file_id=$fileId"
                            val fileInfo = JSONObject(httpGet(getFileUrl)).getJSONObject("result")
                            val filePath = fileInfo.getString("file_path")
                            val ext = filePath.substringAfterLast('.', "tgs")
                            val temp = File.createTempFile("stk_${index}_", ".$ext", cacheDir)

                            val dlUrl = "https://api.telegram.org/file/bot$token/$filePath"
                            val conn = URL(dlUrl).openConnection() as HttpURLConnection
                            conn.inputStream.use { inp -> temp.outputStream().use { out -> inp.copyTo(out) } }
                            uniqueId to temp
                        } catch (_: Exception) {
                            null
                        }
                    }
                }

                for (future in batchJobs) {
                    val res = future.get()
                    if (res != null) {
                        dlOk++
                        downloadedFiles.add(res)
                        dlLogList.add(res.first to true)
                    } else {
                        dlFail++
                        dlLogList.add("فشل تنزيل ملصق" to false)
                    }
                }

                val progress = (dlOk * 50) / total
                updateNotification("جاري تنزيل الملصقات ($dlOk / $total)", progress)
                progressState.value = progressState.value.copy(
                    progress = progress, dlOk = dlOk, dlFail = dlFail, dlLog = dlLogList.toList()
                )

                if (saveJson && (downloadedFiles.size >= 30 || dlOk + dlFail >= total)) {
                    val toConvert = synchronized(downloadedFiles) {
                        val items = downloadedFiles.toList()
                        downloadedFiles.clear()
                        items
                    }

                    toConvert.map { (uid, file) ->
                        conversionPool.submit {
                            try {
                                if (saveOriginal) {
                                    file.copyTo(File(destDir, file.name), overwrite = true)
                                }
                                val jsonText = when {
                                    file.name.endsWith(".tgs", true) -> {
                                        val bytes = file.readBytes()
                                        GZIPInputStream(ByteArrayInputStream(bytes)).bufferedReader(Charsets.UTF_8).use { it.readText() }
                                    }
                                    else -> ""
                                }
                                if (jsonText.isNotBlank()) {
                                    File(destDir, "$uid.json").writeText(jsonText, Charsets.UTF_8)
                                    synchronized(cvLogList) {
                                        cvOk++
                                        cvLogList.add(uid to true)
                                    }
                                }
                            } catch (_: Exception) {
                                synchronized(cvLogList) {
                                    cvFail++
                                    cvLogList.add(uid to false)
                                }
                            } finally {
                                file.delete()
                            }
                        }
                    }.forEach { it.get() }

                    val totalProgress = 50 + ((cvOk * 50) / total)
                    updateNotification("جاري تحويل الملصقات ($cvOk / $total)", totalProgress)
                    progressState.value = progressState.value.copy(
                        progress = totalProgress, cvOk = cvOk, cvFail = cvFail, cvLog = cvLogList.toList()
                    )
                }
            }

            showCompletionNotification(packName, dlOk)
            progressState.value = progressState.value.copy(progress = 100, isRunning = false)

        } catch (e: Exception) {
            updateNotification("فشل تحميل الحزمة: ${e.message}", 0)
            progressState.value = progressState.value.copy(isRunning = false)
        } finally {
            stopForeground(STOP_FOREGROUND_DETACH)
            stopSelf()
        }
    }

    private fun httpGet(urlStr: String): String {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 30000
        return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId, "تحميل الملصقات", NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)

            val headChannel = NotificationChannel(
                "sticker_complete_channel", "اكتمال الحزم", NotificationManager.IMPORTANCE_HIGH
            ).apply { enableVibration(true) }
            manager.createNotificationChannel(headChannel)
        }
    }

    private fun buildNotification(text: String, progress: Int): Notification {
        return NotificationCompat.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Sticker Studio")
            .setContentText(text)
            .setProgress(100, progress, progress == 0)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(text: String, progress: Int) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(notifId, buildNotification(text, progress))
    }

    private fun showCompletionNotification(packName: String, count: Int) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notif = NotificationCompat.Builder(this, "sticker_complete_channel")
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("اكتملت الحزمة بنجاح ✓")
            .setContentText("تم الانتهاء من حزمة [$packName] ($count ملصق)")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        manager.notify((System.currentTimeMillis() % 10000).toInt(), notif)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
