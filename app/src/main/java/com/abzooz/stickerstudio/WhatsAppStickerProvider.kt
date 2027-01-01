package com.abzooz.stickerstudio

import android.content.*
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

data class WhatsAppStickerPack(
    val identifier: String,
    var name: String,
    var trayIconFileName: String = "tray_icon.png",
    val stickerFiles: List<File>,
    val isAnimated: Boolean = true
)

object WhatsAppStickerBridge {
    val activePacks = mutableMapOf<String, WhatsAppStickerPack>()

    fun registerPack(pack: WhatsAppStickerPack) {
        activePacks[pack.identifier] = pack
    }

    fun prepareTrayIcon(context: Context, pack: WhatsAppStickerPack): File {
        val trayDir = File(context.cacheDir, "wa_trays").apply { mkdirs() }
        val trayFile = File(trayDir, "${pack.identifier}_tray.png")
        if (!trayFile.exists() && pack.stickerFiles.isNotEmpty()) {
            try {
                val first = pack.stickerFiles.first()
                val bmp = BitmapFactory.decodeFile(first.absolutePath)
                if (bmp != null) {
                    val scaled = Bitmap.createScaledBitmap(bmp, 96, 96, true)
                    FileOutputStream(trayFile).use { out ->
                        scaled.compress(Bitmap.CompressFormat.PNG, 90, out)
                    }
                    if (scaled !== bmp) scaled.recycle()
                    bmp.recycle()
                }
            } catch (_: Exception) {}
        }
        return trayFile
    }

    fun createInstallIntent(context: Context, pack: WhatsAppStickerPack): Intent {
        return Intent("com.whatsapp.intent.action.ENABLE_STICKER_PACK").apply {
            putExtra("sticker_pack_id", pack.identifier)
            putExtra("sticker_pack_authority", "${context.packageName}.stickercontentprovider")
            putExtra("sticker_pack_name", pack.name)
            flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
        }
    }
}

class WhatsAppStickerProvider : ContentProvider() {

    companion object {
        private const val METADATA = 1
        private const val STICKERS = 2
        private const val STICKERS_ASSET = 3
        private val uriMatcher = UriMatcher(UriMatcher.NO_MATCH)

        fun setupMatcher(authority: String) {
            uriMatcher.addURI(authority, "metadata", METADATA)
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
                    WhatsAppStickerBridge.prepareTrayIcon(ctx, pack)
                    cursor.addRow(arrayOf(
                        pack.identifier,
                        pack.name,
                        "StickerStudio",
                        pack.trayIconFileName,
                        "", "", "", "", "", "", "1", 0,
                        if (pack.isAnimated) 1 else 0 // تفعيل الملصقات المتحركة لواتساب
                    ))
                }
                cursor
            }
            STICKERS -> {
                val packId = uri.lastPathSegment ?: return null
                val pack = WhatsAppStickerBridge.activePacks[packId] ?: return null
                val cursor = MatrixCursor(arrayOf("sticker_file_name", "sticker_pack_animation_data", "sticker_pack_emojis"))
                pack.stickerFiles.forEach { file ->
                    cursor.addRow(arrayOf(file.name, "", "🐱,👍"))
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

            val targetFile = if (fileName.contains("tray", ignoreCase = true) || fileName == pack.trayIconFileName) {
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
        METADATA -> "vnd.android.cursor.dir/vnd.${context?.packageName}.stickercontentprovider.metadata"
        STICKERS -> "vnd.android.cursor.dir/vnd.${context?.packageName}.stickercontentprovider.stickers"
        STICKERS_ASSET -> "image/webp"
        else -> null
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}