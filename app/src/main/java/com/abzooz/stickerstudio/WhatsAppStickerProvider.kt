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
import org.json.JSONArray
import org.json.JSONObject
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
    val activePacks = linkedMapOf<String, WhatsAppStickerPack>()
    private var loadedFromDisk = false
    private var appContext: Context? = null

    private fun dbFile(context: Context) = File(context.filesDir, "whatsapp_packs.json")

    @Synchronized
    fun ensureLoaded(context: Context): List<WhatsAppStickerPack> {
        appContext = context.applicationContext
        if (!loadedFromDisk) {
            loadSavedPacks(context)
        }
        return activePacks.values.toList()
    }

    @Synchronized
    fun loadSavedPacks(context: Context): List<WhatsAppStickerPack> {
        appContext = context.applicationContext
        activePacks.clear()
        loadedFromDisk = true
        val file = dbFile(context)
        if (!file.exists()) return emptyList()

        try {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("identifier")
                val name = obj.optString("name")
                val tray = obj.optString("trayIconFileName", "${id}_tray.png")
                val isAnim = obj.optBoolean("isAnimated", true)
                val customTrayPath = obj.optString("customTrayPath", "")
                val stickersArr = obj.optJSONArray("stickers") ?: JSONArray()

                val files = mutableListOf<File>()
                for (j in 0 until stickersArr.length()) {
                    val f = File(stickersArr.optString(j))
                    if (f.exists() && f.isFile) files.add(f)
                }

                if (id.isNotBlank() && files.size >= 3) {
                    val customTray = if (customTrayPath.isNotBlank()) File(customTrayPath).takeIf { it.exists() } else null
                    activePacks[id] = WhatsAppStickerPack(
                        identifier = id,
                        name = name,
                        trayIconFileName = tray,
                        stickerFiles = files,
                        customTrayFile = customTray,
                        isAnimated = isAnim
                    )
                }
            }
        } catch (_: Exception) {}
        return activePacks.values.toList()
    }

    @Synchronized
    fun savePacks(context: Context) {
        appContext = context.applicationContext
        try {
            val arr = JSONArray()
            activePacks.values.forEach { pack ->
                val obj = JSONObject()
                obj.put("identifier", pack.identifier)
                obj.put("name", pack.name)
                obj.put("trayIconFileName", pack.trayIconFileName)
                obj.put("isAnimated", pack.isAnimated)
                obj.put("customTrayPath", pack.customTrayFile?.absolutePath ?: "")
                val stickersArr = JSONArray()
                pack.stickerFiles.forEach { stickersArr.put(it.absolutePath) }
                obj.put("stickers", stickersArr)
                arr.put(obj)
            }
            dbFile(context).writeText(arr.toString(2), Charsets.UTF_8)
        } catch (_: Exception) {}
    }

    @Synchronized
    fun registerAndSavePacks(context: Context, newPacks: List<WhatsAppStickerPack>) {
        ensureLoaded(context)
        newPacks.forEach { activePacks[it.identifier] = it }
        savePacks(context)
    }

    // توافق مع الاستدعاءات الحالية داخل AppScreens
    @Synchronized
    fun registerPack(pack: WhatsAppStickerPack) {
        ensureLoadedFromKnownContext()
        activePacks[pack.identifier] = pack
        appContext?.let { savePacks(it) }
    }

    @Synchronized
    fun removePack(context: Context, identifier: String) {
        ensureLoaded(context)
        activePacks.remove(identifier)
        savePacks(context)
    }

    @Synchronized
    fun removePack(identifier: String) {
        ensureLoadedFromKnownContext()
        activePacks.remove(identifier)
        appContext?.let { savePacks(it) }
    }

    private fun ensureLoadedFromKnownContext() {
        appContext?.let { ensureLoaded(it) }
    }

    fun prepareTrayIcon(context: Context, pack: WhatsAppStickerPack): File {
        val trayDir = File(context.filesDir, "wa_trays").apply { mkdirs() }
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
            uriMatcher.addURI(authority, "metadata/*", METADATA_PACK)
            uriMatcher.addURI(authority, "stickers/*", STICKERS)
            uriMatcher.addURI(authority, "stickers_asset/*/*", STICKERS_ASSET)
        }
    }

    override fun onCreate(): Boolean {
        val authority = "${context?.packageName}.stickercontentprovider"
        setupMatcher(authority)
        context?.let { WhatsAppStickerBridge.ensureLoaded(it) }
        return true
    }

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?
    ): Cursor? {
        val ctx = context ?: return null
        WhatsAppStickerBridge.ensureLoaded(ctx)

        return when (uriMatcher.match(uri)) {
            METADATA -> {
                val cursor = MatrixCursor(arrayOf(
                    "sticker_pack_identifier", "sticker_pack_name", "sticker_pack_publisher",
                    "sticker_pack_icon", "android_play_store_link", "ios_app_download_link",
                    "sticker_pack_publisher_email", "sticker_pack_publisher_website",
                    "sticker_pack_privacy_policy_website", "sticker_pack_license_agreement_website",
                    "image_data_version", "whatsapp_will_not_cache_stickers",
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
                val packId = uri.lastPathSegment ?: return null
                val pack = WhatsAppStickerBridge.activePacks[packId] ?: return null
                val cursor = MatrixCursor(arrayOf(
                    "sticker_pack_identifier", "sticker_pack_name", "sticker_pack_publisher",
                    "sticker_pack_icon", "android_play_store_link", "ios_app_download_link",
                    "sticker_pack_publisher_email", "sticker_pack_publisher_website",
                    "sticker_pack_privacy_policy_website", "sticker_pack_license_agreement_website",
                    "image_data_version", "whatsapp_will_not_cache_stickers",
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
                    "sticker_emoji",
                    "sticker_accessibility_text"
                ))
                pack.stickerFiles.forEach { file ->
                    cursor.addRow(arrayOf(file.name, "✨", "Sticker"))
                }
                cursor
            }
            else -> null
        }
    }

    override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor? {
        val ctx = context ?: return null
        WhatsAppStickerBridge.ensureLoaded(ctx)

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