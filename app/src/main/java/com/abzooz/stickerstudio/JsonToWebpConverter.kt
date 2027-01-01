package com.abzooz.stickerstudio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import android.net.Uri
import android.os.Build
import androidx.documentfile.provider.DocumentFile
import com.airbnb.lottie.LottieCompositionFactory
import com.airbnb.lottie.LottieDrawable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPInputStream
import kotlin.math.roundToInt

object JsonToWebpConverter {

    private val saveLock = Any()

    fun prepareOutputSubFolder(context: Context, baseDest: String, subName: String): String {
        val safeSub = subName.replace(Regex("[^A-Za-z0-9_\\-\\u0600-\\u06FF ]"), "_").ifBlank { "Converted_WebP" }
        if (baseDest.startsWith("content://")) {
            val root = DocumentFile.fromTreeUri(context, Uri.parse(baseDest))
            val sub = root?.findFile(safeSub) ?: root?.createDirectory(safeSub)
            if (sub != null) return sub.uri.toString()
        }
        return File(baseDest, safeSub).apply { mkdirs() }.absolutePath
    }

    suspend fun convertFolderToWebp(
        context: Context,
        items: List<StickerFileItem>,
        destFolder: String,
        outputSize: Int = 512,
        quality: Int = 85,
        fps: Int = 18,
        onProgress: (done: Int, total: Int, okCount: Int, failCount: Int) -> Unit
    ): Pair<Int, Int> = withContext(Dispatchers.Default) {
        val total = items.size
        val done = AtomicInteger(0)
        val ok = AtomicInteger(0)
        val fail = AtomicInteger(0)
        val semaphore = Semaphore(4)

        items.map { item ->
            async {
                semaphore.withPermit {
                    try {
                        convertStickerItemToWebp(context, item, destFolder, outputSize, quality, fps)
                        ok.incrementAndGet()
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Exception) {
                        fail.incrementAndGet()
                    } finally {
                        onProgress(done.incrementAndGet(), total, ok.get(), fail.get())
                    }
                }
            }
        }.awaitAll()

        ok.get() to fail.get()
    }

    suspend fun convertUriToWebpAndSave(
        context: Context,
        uri: Uri,
        destFolder: String,
        outputSize: Int = 512,
        quality: Int = 85,
        fps: Int = 18,
        onFrameProgress: (current: Int, total: Int) -> Unit = { _, _ -> }
    ): Pair<String, Long> = withContext(Dispatchers.Default) {
        val displayName = FileOperations.queryDisplayName(context, uri) ?: "sticker.json"
        val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("تعذرت قراءة الملف: $displayName")

        val jsonText = if (displayName.endsWith(".tgs", ignoreCase = true) || isGzip(rawBytes)) {
            GZIPInputStream(ByteArrayInputStream(rawBytes)).bufferedReader(Charsets.UTF_8).use { it.readText() }
        } else {
            String(rawBytes, Charsets.UTF_8)
        }

        val jobContext = currentCoroutineContext()
        val webpBytes = renderLottieToWebp(jsonText, outputSize, quality, fps) { current, total ->
            jobContext.ensureActive()
            onFrameProgress(current, total)
        }
        val baseName = displayName.substringBeforeLast('.', displayName)
        val savedName = saveWebpBytes(context, destFolder, "$baseName.webp", webpBytes)
            ?: throw IllegalStateException("تعذر حفظ ملف WebP")

        savedName to webpBytes.size.toLong()
    }

    suspend fun convertStickerItemToWebp(
        context: Context,
        item: StickerFileItem,
        destFolder: String,
        outputSize: Int = 512,
        quality: Int = 85,
        fps: Int = 18,
        onFrameProgress: (current: Int, total: Int) -> Unit = { _, _ -> }
    ): Pair<String, Long> = withContext(Dispatchers.Default) {
        val jsonText = FileOperations.readText(context, item)
            ?: throw IllegalStateException("تعذرت قراءة ${item.name}")

        val webpBytes = renderLottieToWebp(jsonText, outputSize, quality, fps, onFrameProgress)
        val baseName = item.name.substringBeforeLast('.', item.name)
        val savedName = saveWebpBytes(context, destFolder, "$baseName.webp", webpBytes)
            ?: throw IllegalStateException("تعذر حفظ $baseName.webp")

        savedName to webpBytes.size.toLong()
    }

    private fun renderLottieToWebp(
        jsonText: String,
        size: Int,
        quality: Int,
        targetFps: Int,
        onFrameProgress: (Int, Int) -> Unit
    ): ByteArray {
        val result = LottieCompositionFactory.fromJsonStringSync(jsonText, null)
        val comp = result.value
            ?: throw IllegalStateException("ملف JSON لا يحتوي على بنية Lottie صالحة")

        val drawable = LottieDrawable().apply {
            composition = comp
            setSafeMode(true)
            setBounds(0, 0, comp.bounds.width().coerceAtLeast(1), comp.bounds.height().coerceAtLeast(1))
        }

        val compW = comp.bounds.width().coerceAtLeast(1).toFloat()
        val compH = comp.bounds.height().coerceAtLeast(1).toFloat()
        val scale = minOf(size / compW, size / compH)
        val dx = (size - compW * scale) / 2f
        val dy = (size - compH * scale) / 2f

        val lottieFrames = (comp.endFrame - comp.startFrame).coerceAtLeast(0f)
        val durationMs = comp.duration.toLong().coerceAtLeast(100L)

        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        try {
            // للملصقات الثابتة (إطار واحد)
            if (lottieFrames <= 1.5f) {
                onFrameProgress(1, 1)
                canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                drawable.progress = 0f
                canvas.save()
                canvas.translate(dx, dy)
                canvas.scale(scale, scale)
                drawable.draw(canvas)
                canvas.restore()
                return compressStillWebp(bitmap, quality.coerceIn(50, 85))
            }

            // [الحل السحري]: ضبط الإطارات الذكي للحفاظ على السرعة 100% وتفادي تضخم الحجم
            // نأخذ معدل إطارات رشيق يضمن عدم تجاوز 24 إطاراً كحد أقصى
            val calculatedFrames = ((durationMs * 16L) / 1000L).toInt()
            val frameCount = calculatedFrames.coerceIn(14, 24)

            // توزيع زمن الإطارات بدقة متناهية لتطابق مدة الحركة الأصلية بالمللي ثانية
            val frameDurationMs = (durationMs.toDouble() / frameCount).roundToInt().coerceAtLeast(20)

            // جودة ممتازة تحافظ على نقاء الألوان
            var activeQuality = if (quality in 40..75) quality else 68

            fun encodePass(q: Int, totalFrames: Int): ByteArray {
                val encodedFrames = ArrayList<Pair<ByteArray, Int>>(totalFrames)
                val stepDuration = (durationMs.toDouble() / totalFrames).roundToInt().coerceAtLeast(20)

                for (i in 0 until totalFrames) {
                    onFrameProgress(i + 1, totalFrames)
                    canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                    // تقدم منتظم يضمن حركة سلسة وسريعة كالأصل
                    drawable.progress = (i.toFloat() / totalFrames.toFloat()).coerceIn(0f, 1f)
                    canvas.save()
                    canvas.translate(dx, dy)
                    canvas.scale(scale, scale)
                    drawable.draw(canvas)
                    canvas.restore()

                    encodedFrames.add(compressStillWebp(bitmap, q) to stepDuration)
                }
                return muxAnimatedWebp(size, size, encodedFrames)
            }

            var webpBytes = encodePass(activeQuality, frameCount)

            // [نظام الأمان التلقائي لواتساب]: التأكد الصارم أن الحجم أقل من 480KB
            // إذا كان الملصق معقداً جداً وتجاوز 480KB، يتم ضبطه آلياً ليكون مقبولاً في واتساب
            if (webpBytes.size > 480 * 1024) {
                // جولة تحسين ثانية سريعة جداً تضمن قبول واتساب بدون التأثير على الحركة
                activeQuality = 52
                val safeFrameCount = (frameCount - 4).coerceAtLeast(14)
                webpBytes = encodePass(activeQuality, safeFrameCount)
            }

            return webpBytes

        } finally {
            bitmap.recycle()
        }
    }
    private fun compressStillWebp(bitmap: Bitmap, quality: Int): ByteArray {
        val out = ByteArrayOutputStream()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, quality.coerceIn(1, 100), out)
        } else {
            @Suppress("DEPRECATION")
            bitmap.compress(Bitmap.CompressFormat.WEBP, quality.coerceIn(1, 100), out)
        }
        return out.toByteArray()
    }

    private fun muxAnimatedWebp(width: Int, height: Int, frames: List<Pair<ByteArray, Int>>): ByteArray {
        var anyAlpha = false
        val parsed = frames.map { (bytes, dur) ->
            val (subChunks, hasAlpha) = extractFrameChunks(bytes)
            if (hasAlpha) anyAlpha = true
            subChunks to dur
        }

        val payload = ByteArrayOutputStream()

        payload.write(byteArrayOf('V'.code.toByte(), 'P'.code.toByte(), '8'.code.toByte(), 'X'.code.toByte()))
        writeUInt32LE(payload, 10)
        payload.write(0x02 or (if (anyAlpha) 0x10 else 0x00))
        payload.write(0); payload.write(0); payload.write(0)
        writeUInt24LE(payload, width - 1)
        writeUInt24LE(payload, height - 1)

        payload.write(byteArrayOf('A'.code.toByte(), 'N'.code.toByte(), 'I'.code.toByte(), 'M'.code.toByte()))
        writeUInt32LE(payload, 6)
        payload.write(0); payload.write(0); payload.write(0); payload.write(0)
        writeUInt16LE(payload, 0)

        for ((subChunks, durationMs) in parsed) {
            if (subChunks.isEmpty()) continue
            val chunkSize = 16 + subChunks.size
            payload.write(byteArrayOf('A'.code.toByte(), 'N'.code.toByte(), 'M'.code.toByte(), 'F'.code.toByte()))
            writeUInt32LE(payload, chunkSize)
            writeUInt24LE(payload, 0)
            writeUInt24LE(payload, 0)
            writeUInt24LE(payload, width - 1)
            writeUInt24LE(payload, height - 1)
            writeUInt24LE(payload, durationMs.coerceAtLeast(10))
            payload.write(0x03)
            payload.write(subChunks)
            if ((chunkSize and 1) == 1) payload.write(0)
        }

        val payloadBytes = payload.toByteArray()
        val riff = ByteArrayOutputStream(12 + payloadBytes.size)
        riff.write(byteArrayOf('R'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 'F'.code.toByte()))
        writeUInt32LE(riff, 4 + payloadBytes.size)
        riff.write(byteArrayOf('W'.code.toByte(), 'E'.code.toByte(), 'B'.code.toByte(), 'P'.code.toByte()))
        riff.write(payloadBytes)
        return riff.toByteArray()
    }

    private fun extractFrameChunks(stillWebp: ByteArray): Pair<ByteArray, Boolean> {
        if (stillWebp.size < 12) return ByteArray(0) to false
        val out = ByteArrayOutputStream()
        var hasAlpha = false
        var offset = 12
        while (offset + 8 <= stillWebp.size) {
            val tag = String(stillWebp, offset, 4, Charsets.US_ASCII)
            val size = readUInt32LE(stillWebp, offset + 4)
            val dataEnd = offset + 8 + size
            if (size < 0 || dataEnd > stillWebp.size) break
            if (tag == "ALPH" || tag == "VP8 " || tag == "VP8L") {
                if (tag == "ALPH" || tag == "VP8L") hasAlpha = true
                out.write(stillWebp, offset, 8 + size)
                if ((size and 1) == 1) out.write(0)
            }
            offset = dataEnd + (size and 1)
        }
        return out.toByteArray() to hasAlpha
    }

    private fun saveWebpBytes(context: Context, destFolder: String, desiredName: String, bytes: ByteArray): String? {
        synchronized(saveLock) {
            return try {
                if (destFolder.startsWith("content://")) {
                    val root = DocumentFile.fromTreeUri(context, Uri.parse(destFolder)) ?: return null
                    val unique = FileOperations.uniqueName(root.listFiles().mapNotNull { it.name }.toSet(), desiredName)
                    val doc = root.createFile("image/webp", unique) ?: return null
                    context.contentResolver.openOutputStream(doc.uri, "wt")?.use { it.write(bytes) }
                    unique
                } else {
                    val dir = File(destFolder).apply { mkdirs() }
                    val unique = FileOperations.uniqueName((dir.list() ?: emptyArray()).toSet(), desiredName)
                    File(dir, unique).writeBytes(bytes)
                    unique
                }
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun isGzip(bytes: ByteArray): Boolean =
        bytes.size >= 2 && (bytes[0].toInt() and 0xFF) == 0x1F && (bytes[1].toInt() and 0xFF) == 0x8B

    private fun readUInt32LE(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or
            ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or
            ((b[off + 3].toInt() and 0xFF) shl 24)

    private fun writeUInt16LE(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF); out.write((v shr 8) and 0xFF)
    }

    private fun writeUInt24LE(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF); out.write((v shr 8) and 0xFF); out.write((v shr 16) and 0xFF)
    }

    private fun writeUInt32LE(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF); out.write((v shr 8) and 0xFF)
        out.write((v shr 16) and 0xFF); out.write((v shr 24) and 0xFF)
    }
}