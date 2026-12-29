package com.abzooz.stickerstudio

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.zip.GZIPInputStream

object StickerConverter {
    fun convertBytesToLottieJson(c: Context, bytes: ByteArray, fileName: String, uid: String): String {
        val l = fileName.lowercase()
        val json = when {
            l.endsWith(".tgs") -> {
                try {
                    GZIPInputStream(ByteArrayInputStream(bytes)).bufferedReader(Charsets.UTF_8).use { it.readText() }
                } catch (e: Exception) {
                    throw IllegalStateException("ملف TGS تالف: ${e.message}")
                }
            }
            l.endsWith(".json") -> String(bytes, Charsets.UTF_8)
            else -> throw IllegalStateException("صيغة غير مدعومة (يُسمح بـ TGS أو JSON فقط)")
        }
        val p = JSONObject(json)
        if (!p.has("layers") || !p.has("fr") || !p.has("ip") || !p.has("op")) {
            throw IllegalStateException("بنية Lottie غير صالحة")
        }
        return json
    }

    suspend fun convertPickedUriAndSave(c: Context, uri: Uri, dest: String): String {
        val nm = FileOperations.queryDisplayName(c, uri) ?: "sticker.tgs"
        val lower = nm.lowercase()
        if (!lower.endsWith(".tgs") && !lower.endsWith(".json")) {
            throw IllegalStateException("يُسمح فقط بملفات TGS أو JSON")
        }
        val bytes = c.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IllegalStateException("تعذرت القراءة")
        val base = nm.substringBeforeLast('.', nm)
        val json = convertBytesToLottieJson(c, bytes, nm, base)
        return FileOperations.saveTextAsCopy(c, dest, "$base.json", json) ?: throw IllegalStateException("تعذر الحفظ")
    }
}