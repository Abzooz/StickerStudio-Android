package com.abzooz.stickerstudio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.airbnb.lottie.LottieCompositionFactory
import com.airbnb.lottie.LottieDrawable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPInputStream
import kotlin.math.roundToInt

/** Direct Lottie JSON/TGS to animated GIF conversion; WebP is not used as an intermediate. */
object JsonToGifConverter {
    suspend fun convertStickerItemToGif(
        context: Context,
        item: StickerFileItem,
        destFolder: String,
        outputSize: Int = 512,
        quality: Int = 85,
        fps: Int = 18
    ): Pair<String, Long> = withContext(Dispatchers.Default) {
        val bytes = if (item.isUri) {
            context.contentResolver.openInputStream(Uri.parse(item.path))?.use { it.readBytes() }
        } else File(item.path).takeIf { it.isFile }?.readBytes()
        val raw = bytes ?: throw IllegalStateException("تعذرت قراءة " + item.name)
        val json = decode(raw, item.name)
        val gif = render(json, outputSize.coerceIn(128, 512), quality.coerceIn(10, 100), fps.coerceIn(8, 30))
        val base = item.name.substringBeforeLast('.', item.name)
        val saved = save(context, destFolder, base + ".gif", gif)
            ?: throw IllegalStateException("تعذر حفظ GIF")
        saved to gif.size.toLong()
    }

    private fun decode(bytes: ByteArray, name: String): String {
        val compressed = name.endsWith(".tgs", true) ||
            (bytes.size > 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte())
        val json = if (compressed) GZIPInputStream(ByteArrayInputStream(bytes)).bufferedReader(Charsets.UTF_8).use { it.readText() }
            else String(bytes, Charsets.UTF_8)
        if (!json.trimStart().startsWith("{")) throw IllegalArgumentException("الملف ليس JSON/Lottie صالحاً")
        return json
    }

    private fun render(json: String, size: Int, quality: Int, fps: Int): ByteArray {
        val comp = LottieCompositionFactory.fromJsonStringSync(json, null).value
            ?: throw IllegalArgumentException("تعذر قراءة حركة Lottie من JSON")
        val duration = comp.duration.toLong().coerceAtLeast(1L)
        val count = ((duration * fps) / 1000L).toInt().coerceIn(2, 150)
        val delay = (duration.toFloat() / count.toFloat() / 10f).roundToInt().coerceIn(2, 65535)
        val w = comp.bounds.width().coerceAtLeast(1).toFloat()
        val h = comp.bounds.height().coerceAtLeast(1).toFloat()
        val scale = minOf(size / w, size / h)
        val dx = (size - w * scale) / 2f
        val dy = (size - h * scale) / 2f
        val drawable = LottieDrawable().apply {
            composition = comp
            setSafeMode(true)
            setBounds(0, 0, w.toInt(), h.toInt())
        }
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val frames = ArrayList<ByteArray>(count)
        try {
            for (i in 0 until count) {
                canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                drawable.progress = i.toFloat() / count.toFloat()
                canvas.save()
                canvas.translate(dx, dy)
                canvas.scale(scale, scale)
                drawable.draw(canvas)
                canvas.restore()
                frames.add(Gif89Encoder.indexFrame(bitmap, quality))
            }
            return Gif89Encoder.encode(size, size, frames, delay)
        } finally {
            bitmap.recycle()
        }
    }

    private fun save(context: Context, folder: String, requested: String, bytes: ByteArray): String? {
        return try {
            if (folder.startsWith("content://")) {
                val root = DocumentFile.fromTreeUri(context, Uri.parse(folder)) ?: return null
                val name = FileOperations.uniqueName(root.listFiles().mapNotNull { it.name }.toSet(), requested)
                val target = root.createFile("image/gif", name) ?: return null
                context.contentResolver.openOutputStream(target.uri, "wt")?.use { it.write(bytes) } ?: return null
                name
            } else {
                val dir = File(folder).apply { mkdirs() }
                val name = FileOperations.uniqueName((dir.list() ?: emptyArray()).toSet(), requested)
                File(dir, name).writeBytes(bytes)
                name
            }
        } catch (_: Exception) { null }
    }
}

/** GIF89a writer: transparent index plus a 3-3-2 palette and LZW-compressed frames. */
private object Gif89Encoder {
    private val palette = ByteArray(768).also { p ->
        for (i in 1..255) {
            val v = i - 1
            p[i * 3] = ((((v shr 5) and 7) * 255) / 7).toByte()
            p[i * 3 + 1] = ((((v shr 2) and 7) * 255) / 7).toByte()
            p[i * 3 + 2] = (((v and 3) * 255) / 3).toByte()
        }
    }

    fun indexFrame(bitmap: Bitmap, quality: Int): ByteArray {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val result = ByteArray(pixels.size)
        val strength = (quality.coerceIn(10, 100) - 10) / 90f * 0.55f
        var current = FloatArray((w + 2) * 3)
        var next = FloatArray((w + 2) * 3)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val at = y * w + x
                val color = pixels[at]
                if (Color.alpha(color) < 128) {
                    result[at] = 0
                    continue
                }
                val e = (x + 1) * 3
                val r = (Color.red(color) + current[e]).coerceIn(0f, 255f)
                val g = (Color.green(color) + current[e + 1]).coerceIn(0f, 255f)
                val b = (Color.blue(color) + current[e + 2]).coerceIn(0f, 255f)
                val ri = (r.toInt() shr 5).coerceIn(0, 7)
                val gi = (g.toInt() shr 5).coerceIn(0, 7)
                val bi = (b.toInt() shr 6).coerceIn(0, 3)
                result[at] = (1 + (ri shl 5) + (gi shl 2) + bi).coerceAtMost(255).toByte()
                val er = (r - ri * 255f / 7f) * strength
                val eg = (g - gi * 255f / 7f) * strength
                val eb = (b - bi * 255f / 3f) * strength
                if (x + 1 < w) {
                    current[e + 3] += er * 7f / 16f
                    current[e + 4] += eg * 7f / 16f
                    current[e + 5] += eb * 7f / 16f
                }
                if (y + 1 < h) {
                    next[e - 3] += er * 3f / 16f; next[e - 2] += eg * 3f / 16f; next[e - 1] += eb * 3f / 16f
                    next[e] += er * 5f / 16f; next[e + 1] += eg * 5f / 16f; next[e + 2] += eb * 5f / 16f
                    if (x + 1 < w) {
                        next[e + 3] += er / 16f; next[e + 4] += eg / 16f; next[e + 5] += eb / 16f
                    }
                }
            }
            val old = current
            current = next
            next = old
            next.fill(0f)
        }
        return result
    }

    fun encode(width: Int, height: Int, frames: List<ByteArray>, delay: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("GIF89a".toByteArray(Charsets.US_ASCII))
        write16(out, width); write16(out, height)
        out.write(0xF7); out.write(0); out.write(0)
        out.write(palette)
        out.write(byteArrayOf(0x21, 0xFF.toByte(), 0x0B))
        out.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
        out.write(byteArrayOf(0x03, 0x01, 0x00, 0x00, 0x00))
        for (frame in frames) {
            out.write(byteArrayOf(0x21, 0xF9.toByte(), 0x04, 0x09))
            write16(out, delay); out.write(0); out.write(0)
            out.write(0x2C)
            write16(out, 0); write16(out, 0); write16(out, width); write16(out, height)
            out.write(0)
            out.write(8)
            writeBlocks(out, lzw(frame))
        }
        out.write(0x3B)
        return out.toByteArray()
    }

    private fun lzw(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        var buffer = 0
        var bits = 0
        fun emit(code: Int, size: Int) {
            buffer = buffer or (code shl bits)
            bits += size
            while (bits >= 8) {
                out.write(buffer and 255)
                buffer = buffer ushr 8
                bits -= 8
            }
        }
        var codeSize = 9
        var nextCode = 258
        val dict = HashMap<Int, Int>(4096)
        emit(256, codeSize)
        if (data.isNotEmpty()) {
            var prefix = data[0].toInt() and 255
            for (i in 1 until data.size) {
                val value = data[i].toInt() and 255
                val key = (prefix shl 8) or value
                val found = dict[key]
                if (found != null) prefix = found else {
                    emit(prefix, codeSize)
                    if (nextCode < 4096) {
                        dict[key] = nextCode++
                        if (nextCode == (1 shl codeSize) && codeSize < 12) codeSize++
                    } else {
                        emit(256, codeSize)
                        dict.clear()
                        codeSize = 9
                        nextCode = 258
                    }
                    prefix = value
                }
            }
            emit(prefix, codeSize)
        }
        emit(257, codeSize)
        if (bits > 0) out.write(buffer and 255)
        return out.toByteArray()
    }

    private fun writeBlocks(out: ByteArrayOutputStream, data: ByteArray) {
        var offset = 0
        while (offset < data.size) {
            val count = minOf(255, data.size - offset)
            out.write(count)
            out.write(data, offset, count)
            offset += count
        }
        out.write(0)
    }

    private fun write16(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 255)
        out.write((value shr 8) and 255)
    }
}
