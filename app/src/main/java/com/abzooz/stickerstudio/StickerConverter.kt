package com.abzooz.stickerstudio

import android.content.Context
import android.graphics.*
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.GZIPInputStream
import kotlin.math.ceil
import kotlin.math.roundToInt

object StickerConverter {
    fun convertBytesToLottieJson(c: Context, bytes: ByteArray, fileName: String, uid: String): String {
        val l = fileName.lowercase()
        val json = when {
            l.endsWith(".tgs") -> GZIPInputStream(ByteArrayInputStream(bytes)).bufferedReader(Charsets.UTF_8).use { it.readText() }
            l.endsWith(".json") -> String(bytes, Charsets.UTF_8)
            l.endsWith(".webp") -> makeWebpJson(c, bytes, uid)
            l.endsWith(".gif") -> makeGifJson(bytes, uid)
            l.endsWith(".webm") || l.endsWith(".mp4") -> makeVideoJson(c, bytes, uid)
            l.endsWith(".png") || l.endsWith(".jpg") || l.endsWith(".jpeg") || l.endsWith(".bmp") -> {
                val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw IllegalStateException("تعذر فك الصورة")
                try { makeSingleImgJson(b, uid) } finally { b.recycle() }
            }
            else -> throw IllegalStateException("صيغة غير مدعومة")
        }
        val p = JSONObject(json)
        if (!p.has("layers") || !p.has("fr") || !p.has("ip") || !p.has("op")) throw IllegalStateException("بنية Lottie غير صالحة")
        return json
    }

    private fun makeAsset(bmp: Bitmap, id: String, sz: Int = 256): JSONObject {
        val norm = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        try {
            val sc = minOf(sz.toFloat() / bmp.width, sz.toFloat() / bmp.height)
            val w = bmp.width * sc
            val h = bmp.height * sc
            Canvas(norm).drawBitmap(
                bmp, null,
                RectF((sz - w) / 2f, (sz - h) / 2f, (sz + w) / 2f, (sz + h) / 2f),
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            )
            val png = ByteArrayOutputStream().use { norm.compress(Bitmap.CompressFormat.PNG, 90, it); it.toByteArray() }
            return JSONObject().put("id", id).put("w", sz).put("h", sz).put("u", "")
                .put("p", "data:image/png;base64," + Base64.encodeToString(png, Base64.NO_WRAP)).put("e", 1)
        } finally { norm.recycle() }
    }

    private fun makeLayer(nm: String, aid: String, idx: Int, ip: Int, op: Int, sz: Int = 256): JSONObject {
        val mid = sz / 2
        val ks = JSONObject().put("o", JSONObject().put("a", 0).put("k", 100)).put("r", JSONObject().put("a", 0).put("k", 0))
            .put("p", JSONObject().put("a", 0).put("k", JSONArray().put(mid).put(mid).put(0)))
            .put("a", JSONObject().put("a", 0).put("k", JSONArray().put(mid).put(mid).put(0)))
            .put("s", JSONObject().put("a", 0).put("k", JSONArray().put(100).put(100).put(100)))
        return JSONObject().put("ddd", 0).put("ind", idx + 1).put("ty", 2).put("nm", "${nm}_$idx")
            .put("refId", aid).put("sr", 1).put("ks", ks).put("ao", 0).put("ip", ip).put("op", op).put("st", 0).put("bm", 0)
    }

    private fun makeSingleImgJson(bmp: Bitmap, nm: String) = JSONObject()
        .put("v", "5.7.4").put("fr", 30).put("ip", 0).put("op", 1).put("w", 512).put("h", 512).put("nm", nm).put("ddd", 0)
        .put("assets", JSONArray().put(makeAsset(bmp, "img_0", 512)))
        .put("layers", JSONArray().put(makeLayer(nm, "img_0", 0, 0, 1, 512))).toString()

    private fun makeWebpJson(c: Context, bytes: ByteArray, nm: String): String {
        val dec = com.aureusapps.android.webpandroid.decoder.WebPDecoder(c)
        try {
            val buf = ByteBuffer.allocateDirect(bytes.size); buf.put(bytes); buf.flip(); dec.setDataBuffer(buf)
            val info = dec.decodeInfo()
            if (!info.hasAnimation || info.frameCount <= 1) {
                return makeSingleImgJson(dec.decodeNextFrame().frame ?: throw IllegalStateException("خطأ WebP"), nm)
            }
            val fps = 24
            val step = ceil(info.frameCount / 40.0).toInt().coerceAtLeast(1)
            val assets = JSONArray()
            val layers = JSONArray()
            var i = 0; var prev = 0
            while (dec.hasNextFrame()) {
                val d = dec.decodeNextFrame()
                val fr = d.frame ?: break
                if (i % step == 0 || i == info.frameCount - 1) {
                    val cp = fr.copy(Bitmap.Config.ARGB_8888, false)
                    if (cp != null) {
                        val aid = "img_${layers.length()}"
                        try { assets.put(makeAsset(cp, aid, 256)) } finally { cp.recycle() }
                        val end = (d.timestamp * fps / 1000.0).roundToInt().coerceAtLeast(prev + 1)
                        layers.put(makeLayer(nm, aid, layers.length(), prev, end, 256))
                        prev = end
                    }
                }
                i++
            }
            if (layers.length() == 0) throw IllegalStateException("لم يتم استخراج إطارات WebP")
            return JSONObject().put("v", "5.7.4").put("fr", fps).put("ip", 0).put("op", prev.coerceAtLeast(1))
                .put("w", 256).put("h", 256).put("nm", nm).put("ddd", 0).put("assets", assets).put("layers", layers).toString()
        } finally { dec.release() }
    }

    @Suppress("DEPRECATION")
    private fun makeGifJson(bytes: ByteArray, nm: String): String {
        val mv = android.graphics.Movie.decodeByteArray(bytes, 0, bytes.size) ?: throw IllegalStateException("خطأ GIF")
        val dur = mv.duration().coerceAtLeast(100)
        val cnt = ((dur * 15) / 1000).coerceIn(1, 40)
        val bmp = Bitmap.createBitmap(mv.width().coerceAtLeast(1), mv.height().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        val assets = JSONArray()
        val layers = JSONArray()
        try {
            for (i in 0 until cnt) {
                mv.setTime((i * dur) / cnt)
                cv.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                mv.draw(cv, 0f, 0f)
                assets.put(makeAsset(bmp, "img_$i", 256))
                layers.put(makeLayer(nm, "img_$i", i, i, i + 1, 256))
            }
        } finally { bmp.recycle() }
        return JSONObject().put("v", "5.7.4").put("fr", (cnt * 1000f / dur).coerceIn(5f, 30f)).put("ip", 0).put("op", cnt)
            .put("w", 256).put("h", 256).put("nm", nm).put("ddd", 0).put("assets", assets).put("layers", layers).toString()
    }

    private fun makeVideoJson(c: Context, bytes: ByteArray, nm: String): String {
        val tmp = File.createTempFile("sv-", ".webm", c.cacheDir)
        var r: MediaMetadataRetriever? = null
        try {
            tmp.writeBytes(bytes)
            r = MediaMetadataRetriever()
            r.setDataSource(tmp.absolutePath)
            val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: throw IllegalStateException("خطأ فيديو")
            val cnt = ((dur * 15L + 999L) / 1000L).toInt().coerceIn(1, 45)
            val assets = JSONArray()
            val layers = JSONArray()
            for (i in 0 until cnt) {
                val us = (i.toLong() * dur * 1000L / cnt) + 1L
                val fr = (if (Build.VERSION.SDK_INT >= 27) r.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST, 256, 256)
                else r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST)) ?: throw IllegalStateException("خطأ إطار")
                try {
                    assets.put(makeAsset(fr, "img_$i", 256))
                    layers.put(makeLayer(nm, "img_$i", i, i, i + 1, 256))
                } finally { fr.recycle() }
            }
            return JSONObject().put("v", "5.7.4").put("fr", cnt * 1000f / dur.toFloat()).put("ip", 0).put("op", cnt)
                .put("w", 256).put("h", 256).put("nm", nm).put("ddd", 0).put("assets", assets).put("layers", layers).toString()
        } finally { try { r?.release() } catch (_: Exception) {}; tmp.delete() }
    }

    suspend fun convertPickedUriAndSave(c: Context, uri: Uri, dest: String): String {
        val nm = FileOperations.queryDisplayName(c, uri) ?: "sticker.tgs"
        val bytes = c.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IllegalStateException("تعذرت القراءة")
        val base = nm.substringBeforeLast('.', nm)
        val json = convertBytesToLottieJson(c, bytes, nm, base)
        return FileOperations.saveTextAsCopy(c, dest, "$base.json", json) ?: throw IllegalStateException("تعذر الحفظ")
    }
}