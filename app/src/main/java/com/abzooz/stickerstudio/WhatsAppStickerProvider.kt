package com.abzooz.stickerstudio

import android.content.*
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileOutputStream

data class WhatsAppStickerPack(
    val identifier: String,
    var name: String,
    var trayIconFileName: String = "tray.png",
    var stickerFiles: List<File>,
    var customTrayFile: File? = null,
    val isAnimated: Boolean = true
)

object WhatsAppStickerBridge {
    val activePacks = mutableMapOf<String, WhatsAppStickerPack>()

    fun registerPack(pack: WhatsAppStickerPack) {
        activePacks[pack.identifier] = pack
    }

    fun removePack(identifier: String) {
        activePacks.remove(identifier)
    }

    // تجهيز أيقونة 96x96 مطابقة تماماً لمواصفات واتساب
    fun prepareTrayIcon(context: Context, pack: WhatsAppStickerPack): File {
        val trayDir = File(context.cacheDir, "wa_trays").apply { mkdirs() }
        val trayFile = File(trayDir, "${pack.identifier}_tray.png")
        
        if (!trayFile.exists() || trayFile.length() == 0L) {
            try {
                val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                canvas.drawColor(Color.TRANSPARENT)

                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#00C4A7")
                    style = Paint.Style.FILL
                }
                canvas.drawCircle(48f, 48f, 44f, paint)

                val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    textSize = 42f
                    textAlign = Paint.Align.CENTER
                }
                canvas.drawText("★", 48f, 62f, textPaint)

                FileOutputStream(trayFile).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 95, out)
                }
                bitmap.recycle()
            } catch (_: Exception) {}
        }
        return trayFile
    }

    fun createInstallIntent(context: Context, pack: WhatsAppStickerPack): Intent {
        val authority = "${context.packageName}.stickercontentprovider"
        return Intent("com.whatsapp.intent.action.ENABLE_STICKER_PACK").apply {
            putExtra("sticker_pack_id", pack.identifier)
            putExtra("sticker_pack_authority", authority)
            putExtra("sticker_pack_name", pack.name)
            flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
        }
    }
}

class WhatsAppStickerProvider : ContentProvider() {

    companion object {
        private const val METADATA = 1
        private const val METADATA_PACK = 2
        private const val STICKERS = 3
        private const val STICKERS_ASSET = 4
        private val uriMatcher = UriMatcher(UriMatcher.NO_MATCH)

        fun setupMatcher(authority: String) {
            uriMatcher.addURI(authority, "metadata", METADATA)
            // [الحل الأساسي]: السماح لواتساب بطلب الحزمة المحددة بالاسم
            uriMatcher.addURI(authority, "metadata/*", METADATA_PACK)
            uriMatcher.addURI(authority, "stickers/*", STICKERS)
            uriMatcher.addURI(authority, "stickers_asset/*/*", STICKERS_ASSET)
        }
    }

    override fun onCreate(): Boolean {
        val authority = "${context?.packageName}.stickercontentprovider"
        setupMatcher(authority)
        return true
    }

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?
    ): Cursor? {
        val ctx = context ?: return null
        return when (uriMatcher.match(uri)) {
            METADATA -> {
                val cursor = MatrixCursor(arrayOf(
                    "sticker_pack_identifier", "sticker_pack_name", "sticker_pack_publisher",
                    "sticker_pack_icon", "android_play_store_link", "ios_app_store_link",
                    "publisher_email", "publisher_website", "privacy_policy_website",
                    "license_agreement_website", "image_data_version", "avoid_cache",
                    "animated_sticker_pack"
                ))
                WhatsAppStickerBridge.activePacks.values.forEach { pack ->
                    cursor.addRow(arrayOf(
                        pack.identifier,
                        pack.name,
                        "StickerStudio",
                        "${pack.identifier}_tray.png",
                        "", "", "", "", "", "", "1", 0,
                        if (pack.isAnimated) 1 else 0
                    ))
                }
                cursor
            }
            METADATA_PACK -> {
                // تلبية طلب واتساب عند فحص الحزمة المحددة
                val packId = uri.lastPathSegment ?: return null
                val pack = WhatsAppStickerBridge.activePacks[packId] ?: return null
                val cursor = MatrixCursor(arrayOf(
                    "sticker_pack_identifier", "sticker_pack_name", "sticker_pack_publisher",
                    "sticker_pack_icon", "android_play_store_link", "ios_app_store_link",
                    "publisher_email", "publisher_website", "privacy_policy_website",
                    "license_agreement_website", "image_data_version", "avoid_cache",
                    "animated_sticker_pack"
                ))
                cursor.addRow(arrayOf(
                    pack.identifier,
                    pack.name,
                    "StickerStudio",
                    "${pack.identifier}_tray.png",
                    "", "", "", "", "", "", "1", 0,
                    if (pack.isAnimated) 1 else 0
                ))
                cursor
            }
            STICKERS -> {
                val packId = uri.lastPathSegment ?: return null
                val pack = WhatsAppStickerBridge.activePacks[packId] ?: return null
                val cursor = MatrixCursor(arrayOf(
                    "sticker_file_name",
                    "sticker_pack_animation_data",
                    "sticker_pack_emojis"
                ))
                pack.stickerFiles.forEach { file ->
                    cursor.addRow(arrayOf(file.name, "", "🐱,✨"))
                }
                cursor
            }
            else -> null
        }
    }

    override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor? {
        val ctx = context ?: return null
        if (uriMatcher.match(uri) == STICKERS_ASSET) {
            val segments = uri.pathSegments
            val packId = segments[1]
            val fileName = segments[2]
            val pack = WhatsAppStickerBridge.activePacks[packId] ?: return null

            val targetFile = if (fileName.endsWith("_tray.png") || fileName == pack.trayIconFileName) {
                WhatsAppStickerBridge.prepareTrayIcon(ctx, pack)
            } else {
                pack.stickerFiles.find { it.name == fileName }
            }

            if (targetFile != null && targetFile.exists()) {
                val pfd = ParcelFileDescriptor.open(targetFile, ParcelFileDescriptor.MODE_READ_ONLY)
                return AssetFileDescriptor(pfd, 0, targetFile.length())
            }
        }
        return null
    }

    override fun getType(uri: Uri): String? = when (uriMatcher.match(uri)) {
        METADATA, METADATA_PACK -> "vnd.android.cursor.dir/vnd.${context?.packageName}.stickercontentprovider.metadata"
        STICKERS -> "vnd.android.cursor.dir/vnd.${context?.packageName}.stickercontentprovider.stickers"
        STICKERS_ASSET -> "image/webp"
        else -> null
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}