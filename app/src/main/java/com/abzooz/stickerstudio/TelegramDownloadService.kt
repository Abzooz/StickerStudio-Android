package com.abzooz.stickerstudio

import android.app.*
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

enum class QueueItemStatus { WAITING, RUNNING, DONE, FAILED }
data class PackQueueItem(val id: Long, val link: String, val packName: String, val saveJson: Boolean, val saveOriginal: Boolean, val status: QueueItemStatus = QueueItemStatus.WAITING)
data class LogEntry(val label: String, val success: Boolean)
data class DownloadProgressState(
    val activePackName: String = "", val progress: Int = 0, val isRunning: Boolean = false,
    val dlOk: Int = 0, val dlFail: Int = 0, val cvOk: Int = 0, val cvFail: Int = 0,
    val dlLog: List<LogEntry> = emptyList(), val cvLog: List<LogEntry> = emptyList(),
    val queue: List<PackQueueItem> = emptyList()
)

private data class DownloadedTemp(val uid: String, val path: String, val tmp: File?)

class TelegramDownloadService : Service() {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var wakeLock: PowerManager.WakeLock? = null

    companion object {
        private const val CH_PROG = "sticker_dl_prog"
        private const val CH_DONE = "sticker_dl_done"
        private const val NOTIF_ID = 1001
        val progressState = MutableStateFlow(DownloadProgressState())
        private val pendingQueue = ConcurrentLinkedQueue<PackQueueItem>()
        private val active = AtomicBoolean(false)
        @Volatile private var cancelFlag = false
        private var seq = 1L

        fun enqueuePack(c: Context, link: String, pack: String, json: Boolean, orig: Boolean): Boolean {
            if (progressState.value.queue.count { it.status == QueueItemStatus.WAITING } >= 10) return false
            cancelFlag = false
            val item = PackQueueItem(seq++, link, pack, json, orig, QueueItemStatus.WAITING)
            pendingQueue.add(item)
            progressState.value = progressState.value.copy(queue = progressState.value.queue + item)
            val intent = Intent(c, TelegramDownloadService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) c.startForegroundService(intent) else c.startService(intent)
            return true
        }

        fun removeWaitingItem(id: Long) {
            pendingQueue.removeAll { it.id == id }
            progressState.value = progressState.value.copy(queue = progressState.value.queue.filterNot { it.id == id && it.status != QueueItemStatus.RUNNING })
        }

        fun cancelAll() {
            cancelFlag = true
            pendingQueue.clear()
            progressState.value = progressState.value.copy(
                isRunning = false, activePackName = "", progress = 0,
                queue = progressState.value.queue.filter { it.status == QueueItemStatus.DONE }
            )
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CH_PROG, "تقدم التحميل", NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel(CH_DONE, "اكتمال الحزم", NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true) })
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIF_ID, buildProgNotif("جاري تجهيز التحميل...", 0))
        if (active.compareAndSet(false, true)) {
            try {
                wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "StickerStudio::DL").apply { acquire(20 * 60 * 1000L) }
            } catch (_: Exception) {}
            scope.launch {
                try {
                    while (!cancelFlag) {
                        val next = pendingQueue.poll() ?: break
                        processPack(next)
                    }
                } finally {
                    active.set(false)
                    try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Exception) {}
                    progressState.value = progressState.value.copy(isRunning = false, activePackName = "")
                    ServiceCompat.stopForeground(this@TelegramDownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun setStatus(id: Long, s: QueueItemStatus) {
        progressState.value = progressState.value.copy(queue = progressState.value.queue.map { if (it.id == id) it.copy(status = s) else it })
    }

    private suspend fun processPack(item: PackQueueItem) {
        val token = SettingsManager.getToken(this)
        val jDest = SettingsManager.getFolderPath(this, "folder_json", "")
        val oDest = SettingsManager.getFolderPath(this, "folder_orig", "")
        setStatus(item.id, QueueItemStatus.RUNNING)
        progressState.value = progressState.value.copy(
            activePackName = item.packName, progress = 0, isRunning = true,
            dlOk = 0, dlFail = 0, cvOk = 0, cvFail = 0, dlLog = emptyList(), cvLog = emptyList()
        )
        updateProgNotif("حزمة: ${item.packName}", 0)

        try {
            val packUrl = "https://api.telegram.org/bot$token/getStickerSet?name=${item.packName}"
            val res = JSONObject(httpGet(packUrl))
            if (!res.optBoolean("ok")) throw IllegalStateException(res.optString("description", "خطأ تيليجرام"))
            val stickers = res.getJSONObject("result").getJSONArray("stickers")
            val total = stickers.length()
            if (total == 0) throw IllegalStateException("الحزمة فارغة")
            // نفحص مسار كل ملف عبر getFile، ثم ننزّل ملفات TGS فقط عند طلب JSON دون الأصل.
            // لا نعتمد على نوع الملصق (ثابت/متحرك) في بيانات الحزمة؛ الامتداد الفعلي هو الفيصل.
            val downloadIndices = (0 until total).toList()
            val downloadTotal = total
            val safe = item.packName.replace(Regex("[^A-Za-z0-9_-]"), "_")
            val jOut = if (item.saveJson) ensureSub(jDest, safe) else null
            val oOut = if (item.saveOriginal) ensureSub(oDest, safe) else null

            val buf = Collections.synchronizedList(mutableListOf<DownloadedTemp>())
            val dlLogs = Collections.synchronizedList(mutableListOf<LogEntry>())
            val cvLogs = Collections.synchronizedList(mutableListOf<LogEntry>())
            var dlOk = 0; var dlFail = 0; var cvOk = 0; var cvFail = 0
            val dlPool = Executors.newFixedThreadPool(5)
            val cvPool = Executors.newFixedThreadPool(4)

            fun flush() {
                val batch = synchronized(buf) { buf.toList().also { buf.clear() } }
                val futures = batch.map { d ->
                    cvPool.submit(Runnable {
                        try {
                            val ext = d.path.substringAfterLast('.', "tgs").lowercase()
                            // غير TGS يُستبعد قبل تنزيل محتوى الملف؛ نكتفي بتسجيل التجاوز.
                            if (d.tmp == null) {
                                if (item.saveJson) synchronized(cvLogs) {
                                    cvOk++
                                    cvLogs.add(LogEntry("${d.uid}.$ext (تجاوز)", true))
                                }
                                return@Runnable
                            }
                            val b = d.tmp.readBytes()
                            // حفظ الحزم الأصلية كما هي دائماً
                            if (item.saveOriginal && oOut != null) {
                                saveBytes(oOut, "${d.uid}.$ext", b)
                            }
                            // تحويل TGS فقط إلى JSON وتجاوز الباقي بسلاسة واحتسابه مكتملاً
                            if (item.saveJson && jOut != null) {
                                if (ext == "tgs") {
                                    val j = StickerConverter.convertBytesToLottieJson(this@TelegramDownloadService, b, d.path, d.uid)
                                    saveBytes(jOut, "${d.uid}.json", j.toByteArray(Charsets.UTF_8))
                                    synchronized(cvLogs) { cvOk++; cvLogs.add(LogEntry("${d.uid}.json", true)) }
                                } else {
                                    synchronized(cvLogs) {
                                        cvOk++
                                        cvLogs.add(LogEntry("${d.uid}.$ext (تجاوز)", true))
                                    }
                                }
                            }
                        } catch (_: Exception) {
                            if (item.saveJson) synchronized(cvLogs) { cvFail++; cvLogs.add(LogEntry("${d.uid}.json", false)) }
                        } finally { d.tmp?.delete() }
                    })
                }
                futures.forEach { it.get() }
                val denom = if (item.saveJson) downloadTotal * 2 else downloadTotal
                val pct = ((dlOk + dlFail + if (item.saveJson) cvOk + cvFail else 0) * 100 / denom.coerceAtLeast(1)).coerceIn(0, 100)
                updateProgNotif("${item.packName} ($pct%)", pct)
                progressState.value = progressState.value.copy(progress = pct, cvOk = cvOk, cvFail = cvFail, cvLog = cvLogs.toList())
            }

            try {
                for (i in downloadIndices.indices step 5) {
                    if (cancelFlag) break
                    val chunk = downloadIndices.subList(i, minOf(i + 5, downloadTotal))
                    val futs = chunk.map { idx ->
                        dlPool.submit(Callable<DownloadedTemp?> {
                            var tmpRef: File? = null
                            try {
                                val st = stickers.getJSONObject(idx)
                                val uid = st.optString("file_unique_id", "stk_${idx + 1}")
                                val fileId = st.getString("file_id")
                                val fileInfoUrl = "https://api.telegram.org/bot$token/getFile?file_id=$fileId"
                                val path = JSONObject(httpGet(fileInfoUrl)).getJSONObject("result").getString("file_path")
                                val ext = path.substringAfterLast('.', "tgs").lowercase()
                                if (item.saveJson && !item.saveOriginal && ext != "tgs") {
                                    return@Callable DownloadedTemp(uid, path, null)
                                }
                                val tempFile = File.createTempFile("tg_", ".$ext", cacheDir)
                                tmpRef = tempFile
                                val fileUrl = "https://api.telegram.org/file/bot$token/$path"
                                val c = URL(fileUrl).openConnection() as HttpURLConnection
                                c.connectTimeout = 15000; c.readTimeout = 45000
                                c.inputStream.use { inp -> tempFile.outputStream().use { out -> inp.copyTo(out) } }
                                DownloadedTemp(uid, path, tempFile)
                            } catch (_: Exception) {
                                tmpRef?.delete()
                                null
                            }
                        })
                    }
                    futs.forEachIndexed { off, f ->
                        val r = f.get()
                        if (r != null) {
                            dlOk++
                            buf.add(r)
                            val ext = r.path.substringAfterLast('.', "tgs")
                            dlLogs.add(LogEntry("${r.uid}.$ext", true))
                        } else {
                            dlFail++
                            dlLogs.add(LogEntry("stk_${chunk[off] + 1}", false))
                        }
                    }
                    val denom = if (item.saveJson) downloadTotal * 2 else downloadTotal
                    val pct = ((dlOk + dlFail + if (item.saveJson) cvOk + cvFail else 0) * 100 / denom.coerceAtLeast(1)).coerceIn(1, 99)
                    updateProgNotif("${item.packName} ($dlOk/$downloadTotal)", pct)
                    progressState.value = progressState.value.copy(progress = pct, dlOk = dlOk, dlFail = dlFail, dlLog = dlLogs.toList())
                    if (buf.size >= 30 || (dlOk + dlFail) >= downloadTotal) flush()
                }
                if (buf.isNotEmpty() && !cancelFlag) flush()
            } finally {
                dlPool.shutdownNow()
                cvPool.shutdownNow()
                buf.forEach { it.tmp?.delete() }
            }

            if (!cancelFlag && dlOk > 0) {
                PackHistoryManager.recordPack(this, item.packName, item.saveJson, item.saveOriginal)
                setStatus(item.id, QueueItemStatus.DONE)
                progressState.value = progressState.value.copy(progress = 100)
                notifyHeadsUp("اكتملت الحزمة ✓", "حزمة [${item.packName}] ($dlOk ملصق)")
            } else if (!cancelFlag) {
                setStatus(item.id, QueueItemStatus.FAILED)
                notifyHeadsUp("فشلت الحزمة", item.packName)
            }
        } catch (e: Exception) {
            setStatus(item.id, QueueItemStatus.FAILED)
            notifyHeadsUp("فشلت حزمة [${item.packName}]", e.message ?: "خطأ")
        }
    }

    private fun ensureSub(parent: String, sub: String): Any = if (parent.startsWith("content://")) {
        val r = DocumentFile.fromTreeUri(this, Uri.parse(parent)) ?: throw IllegalStateException("مجلد غير متاح")
        r.findFile(sub) ?: r.createDirectory(sub) ?: throw IllegalStateException("تعذر إنشاء المجلد")
    } else {
        File(parent, sub).apply { mkdirs() }
    }

    private fun saveBytes(folder: Any, name: String, b: ByteArray) {
        if (folder is DocumentFile) {
            synchronized(folder) {
                val u = FileOperations.uniqueName(folder.listFiles().mapNotNull { it.name }.toSet(), name)
                folder.createFile("application/octet-stream", u)?.let { d ->
                    contentResolver.openOutputStream(d.uri, "wt")?.use { it.write(b) }
                }
            }
        } else if (folder is File) {
            synchronized(folder) {
                val u = FileOperations.uniqueName((folder.list() ?: emptyArray()).toSet(), name)
                File(folder, u).writeBytes(b)
            }
        }
    }

    private fun httpGet(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 30000
        val code = c.responseCode
        val s = if (code in 200..299) c.inputStream else c.errorStream
        val body = s?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
        if (code !in 200..299) throw IllegalStateException("HTTP $code")
        return body
    }

    private fun buildProgNotif(text: String, pct: Int): Notification = NotificationCompat.Builder(this, CH_PROG)
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setContentTitle("Sticker Studio")
        .setContentText(text)
        .setContentIntent(
            PendingIntent.getActivity(
                this, 0, Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        )
        .setProgress(100, pct, pct == 0)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .build()

    private fun updateProgNotif(t: String, p: Int) {
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIF_ID, buildProgNotif(t, p))
    }

    private fun notifyHeadsUp(title: String, msg: String) {
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(
            (System.currentTimeMillis() % 100000).toInt(),
            NotificationCompat.Builder(this, CH_DONE)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(title)
                .setContentText(msg)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .build()
        )
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }
    override fun onBind(intent: Intent?): IBinder? = null
}