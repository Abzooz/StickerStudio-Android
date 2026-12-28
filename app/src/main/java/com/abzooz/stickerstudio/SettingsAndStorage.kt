package com.abzooz.stickerstudio

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

data class StickerFileItem(
    val name: String,
    val path: String,
    val isUri: Boolean = false,
    val size: Long = 0L,
    val modified: Long = 0L,
    val folderLabel: String = ""
)

data class ViewedFolderEntry(
    val name: String,
    val path: String,
    val isUri: Boolean = false
)

object SettingsManager {
    private fun sp(c: Context) = c.getSharedPreferences("sticker_studio_prefs", Context.MODE_PRIVATE)
    fun getSortMode(c: Context) = sp(c).getString("sort_mode", "name-asc") ?: "name-asc"
    fun setSortMode(c: Context, m: String) = sp(c).edit().putString("sort_mode", m).apply()
    fun getViewMode(c: Context) = sp(c).getString("view_mode", "grid") ?: "grid"
    fun setViewMode(c: Context, m: String) = sp(c).edit().putString("view_mode", m).apply()
    fun getGridCols(c: Context) = sp(c).getInt("grid_cols", 4).coerceIn(1, 9)
    fun setGridCols(c: Context, v: Int) = sp(c).edit().putInt("grid_cols", v.coerceIn(1, 9)).apply()
    fun getGridRows(c: Context) = sp(c).getInt("grid_rows", 4).coerceIn(1, 9)
    fun setGridRows(c: Context, v: Int) = sp(c).edit().putInt("grid_rows", v.coerceIn(1, 9)).apply()
    fun getListCount(c: Context) = sp(c).getInt("list_count", 5).coerceIn(1, 20)
    fun setListCount(c: Context, v: Int) = sp(c).edit().putInt("list_count", v.coerceIn(1, 20)).apply()
    fun getToken(c: Context) = sp(c).getString("telegram_token", "") ?: ""
    fun setToken(c: Context, t: String) = sp(c).edit().putString("telegram_token", t.trim()).apply()
    fun getFolderPath(c: Context, k: String, def: String = "") = sp(c).getString(k, def) ?: def
    fun setFolderPath(c: Context, k: String, p: String) = sp(c).edit().putString(k, p).apply()

    fun getFolderDisplayName(path: String): String {
        if (path.isBlank()) return "غير محدد"
        if (path.startsWith("content://")) {
            return Uri.parse(path).lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/') ?: "مجلد نظام"
        }
        return File(path).name.ifBlank { path }
    }

    fun getViewedFolders(c: Context): List<ViewedFolderEntry> {
        val out = mutableListOf<ViewedFolderEntry>()
        try {
            val arr = JSONArray(sp(c).getString("viewed_folders_json", "[]") ?: "[]")
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(ViewedFolderEntry(o.optString("name"), o.optString("path"), o.optBoolean("isUri")))
            }
        } catch (_: Exception) {}
        return out
    }

    fun addViewedFolder(c: Context, entry: ViewedFolderEntry) {
        saveViewed(c, (listOf(entry) + getViewedFolders(c).filter { it.path != entry.path }).take(30))
    }

    fun removeViewedFolder(c: Context, path: String) {
        saveViewed(c, getViewedFolders(c).filter { it.path != path })
    }

    private fun saveViewed(c: Context, list: List<ViewedFolderEntry>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("name", it.name).put("path", it.path).put("isUri", it.isUri)) }
        sp(c).edit().putString("viewed_folders_json", arr.toString()).apply()
    }
}

object FavoritesManager {
    private fun sp(c: Context) = c.getSharedPreferences("sticker_studio_favs", Context.MODE_PRIVATE)
    fun getFavoriteStickerNames(c: Context): Set<String> = sp(c).getStringSet("fav_names", emptySet())?.toSet() ?: emptySet()
    fun isStickerFavorite(c: Context, name: String) = getFavoriteStickerNames(c).contains(name)

    fun getFavoriteStickers(c: Context): List<StickerFileItem> {
        val out = mutableListOf<StickerFileItem>()
        try {
            val arr = JSONArray(sp(c).getString("fav_items_json", "[]") ?: "[]")
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val p = o.optString("path")
                if (p.isNotBlank()) {
                    out.add(StickerFileItem(o.optString("name"), p, o.optBoolean("isUri"), o.optLong("size"), o.optLong("modified"), o.optString("folderLabel")))
                }
            }
        } catch (_: Exception) {}
        return out
    }

    fun toggleStickerFavorite(c: Context, item: StickerFileItem): Boolean {
        val list = getFavoriteStickers(c).toMutableList()
        val exists = list.any { it.name == item.name }
        if (exists) list.removeAll { it.name == item.name } else list.add(0, item)
        saveFavs(c, list)
        return !exists
    }

    fun addStickersToFavorites(c: Context, items: List<StickerFileItem>): Int {
        val list = getFavoriteStickers(c).toMutableList()
        val names = list.map { it.name }.toMutableSet()
        var added = 0
        for (it in items) if (names.add(it.name)) { list.add(0, it); added++ }
        saveFavs(c, list)
        return added
    }

    private fun saveFavs(c: Context, list: List<StickerFileItem>) {
        val arr = JSONArray()
        val names = mutableSetOf<String>()
        list.forEach {
            names.add(it.name)
            arr.put(
                JSONObject()
                    .put("name", it.name)
                    .put("path", it.path)
                    .put("isUri", it.isUri)
                    .put("size", it.size)
                    .put("modified", it.modified)
                    .put("folderLabel", it.folderLabel)
            )
        }
        sp(c).edit().putStringSet("fav_names", names).putString("fav_items_json", arr.toString()).apply()
        val logs = SettingsManager.getFolderPath(c, "folder_logs", "")
        if (logs.isNotBlank() && !logs.startsWith("content://")) {
            try { File(logs).apply { mkdirs() }.let { File(it, "favorite-stickers.json").writeText(arr.toString(2), Charsets.UTF_8) } } catch (_: Exception) {}
        }
    }

    fun isFolderFavorite(c: Context, path: String) = sp(c).getStringSet("fav_folders", emptySet())?.contains(path) == true

    fun toggleFolderFavorite(c: Context, path: String): Boolean {
        val set = sp(c).getStringSet("fav_folders", emptySet())?.toMutableSet() ?: mutableSetOf()
        val added = if (set.contains(path)) { set.remove(path); false } else { set.add(path); true }
        sp(c).edit().putStringSet("fav_folders", set).apply()
        val logs = SettingsManager.getFolderPath(c, "folder_logs", "")
        if (logs.isNotBlank() && !logs.startsWith("content://")) {
            try { File(logs).apply { mkdirs() }.let { File(it, "favorite-folders.txt").writeText(set.joinToString("\n"), Charsets.UTF_8) } } catch (_: Exception) {}
        }
        return added
    }
}

object PackHistoryManager {
    private fun fn(orig: Boolean) = if (orig) "original-packs.txt" else "json-packs.txt"

    fun readHistory(c: Context, orig: Boolean): MutableSet<String> {
        val set = linkedSetOf<String>()
        val name = fn(orig)
        val internal = File(c.filesDir, name)
        if (internal.exists()) {
            internal.readLines(Charsets.UTF_8).map { it.trim() }.filter { it.isNotEmpty() }.forEach { set.add(it) }
        }
        val logs = SettingsManager.getFolderPath(c, "folder_logs", "")
        if (logs.isNotBlank()) try {
            if (logs.startsWith("content://")) {
                DocumentFile.fromTreeUri(c, Uri.parse(logs))?.findFile(name)?.let { d ->
                    c.contentResolver.openInputStream(d.uri)?.bufferedReader(Charsets.UTF_8)?.use { r ->
                        r.readLines().map { it.trim() }.filter { it.isNotEmpty() }.forEach { set.add(it) }
                    }
                }
            } else {
                val f = File(logs, name)
                if (f.exists()) f.readLines(Charsets.UTF_8).map { it.trim() }.filter { it.isNotEmpty() }.forEach { set.add(it) }
            }
        } catch (_: Exception) {}
        return set
    }

    fun hasPack(c: Context, pack: String, json: Boolean, orig: Boolean) =
        (json && readHistory(c, false).contains(pack.trim())) || (orig && readHistory(c, true).contains(pack.trim()))

    fun recordPack(c: Context, pack: String, json: Boolean, orig: Boolean) {
        if (json) append(c, pack.trim(), false)
        if (orig) append(c, pack.trim(), true)
    }

    private fun append(c: Context, pack: String, orig: Boolean) {
        if (pack.isBlank()) return
        val name = fn(orig)
        val set = readHistory(c, orig)
        set.add(pack)
        val content = set.joinToString("\n", postfix = "\n")
        try { File(c.filesDir, name).writeText(content, Charsets.UTF_8) } catch (_: Exception) {}
        val logs = SettingsManager.getFolderPath(c, "folder_logs", "")
        if (logs.isNotBlank()) try {
            if (logs.startsWith("content://")) {
                val root = DocumentFile.fromTreeUri(c, Uri.parse(logs))
                val doc = root?.findFile(name) ?: root?.createFile("text/plain", name)
                if (doc != null) c.contentResolver.openOutputStream(doc.uri, "wt")?.bufferedWriter(Charsets.UTF_8)?.use { it.write(content) }
            } else {
                File(logs).apply { mkdirs() }.let { File(it, name).writeText(content, Charsets.UTF_8) }
            }
        } catch (_: Exception) {}
    }
}

object FileOperations {
    suspend fun listJsonFiles(c: Context, pathOrUri: String): List<StickerFileItem> = withContext(Dispatchers.IO) {
        if (pathOrUri.startsWith("content://")) {
            val root = DocumentFile.fromTreeUri(c, Uri.parse(pathOrUri)) ?: return@withContext emptyList()
            val out = mutableListOf<StickerFileItem>()
            fun walkDoc(d: DocumentFile) {
                for (ch in d.listFiles()) {
                    val nm = ch.name ?: continue
                    if (ch.isDirectory) walkDoc(ch)
                    else if (nm.endsWith(".json", true)) out.add(StickerFileItem(nm, ch.uri.toString(), true, ch.length(), ch.lastModified()))
                }
            }
            walkDoc(root)
            return@withContext out
        }
        val root = File(pathOrUri)
        if (!root.exists() || !root.isDirectory) return@withContext emptyList()
        val out = mutableListOf<StickerFileItem>()
        fun walk(d: File) {
            d.listFiles()?.forEach { f ->
                if (f.isDirectory) walk(f)
                else if (f.name.endsWith(".json", true)) out.add(StickerFileItem(f.name, f.absolutePath, false, f.length(), f.lastModified()))
            }
        }
        walk(root)
        out
    }

    suspend fun readText(c: Context, item: StickerFileItem): String? = withContext(Dispatchers.IO) {
        try {
            if (item.isUri || item.path.startsWith("content://"))
                c.contentResolver.openInputStream(Uri.parse(item.path))?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            else File(item.path).readText(Charsets.UTF_8)
        } catch (_: Exception) { null }
    }

    suspend fun writeText(c: Context, pathOrUri: String, content: String): Boolean = withContext(Dispatchers.IO) {
        try {
            if (pathOrUri.startsWith("content://"))
                c.contentResolver.openOutputStream(Uri.parse(pathOrUri), "wt")?.bufferedWriter(Charsets.UTF_8)?.use { it.write(content) }
            else File(pathOrUri).writeText(content, Charsets.UTF_8)
            true
        } catch (_: Exception) { false }
    }

    suspend fun saveTextAsCopy(c: Context, destFolder: String, desiredName: String, content: String): String? = withContext(Dispatchers.IO) {
        try {
            if (destFolder.startsWith("content://")) {
                val root = DocumentFile.fromTreeUri(c, Uri.parse(destFolder)) ?: return@withContext null
                val u = uniqueName(root.listFiles().mapNotNull { it.name }.toSet(), desiredName)
                val doc = root.createFile("application/json", u) ?: return@withContext null
                c.contentResolver.openOutputStream(doc.uri, "wt")?.bufferedWriter(Charsets.UTF_8)?.use { it.write(content) }
                u
            } else {
                val dir = File(destFolder).apply { mkdirs() }
                val u = uniqueName((dir.list() ?: emptyArray()).toSet(), desiredName)
                File(dir, u).writeText(content, Charsets.UTF_8)
                u
            }
        } catch (_: Exception) { null }
    }

    suspend fun copyFilesFast(c: Context, items: List<StickerFileItem>, dest: String): Int = withContext(Dispatchers.IO) {
        if (dest.startsWith("content://")) {
            val root = DocumentFile.fromTreeUri(c, Uri.parse(dest)) ?: return@withContext 0
            val names = root.listFiles().mapNotNull { it.name }.toMutableSet()
            var n = 0
            for (it in items) try {
                val u = uniqueName(names, it.name); names.add(u)
                val t = root.createFile("application/json", u) ?: continue
                val inp = if (it.isUri || it.path.startsWith("content://")) c.contentResolver.openInputStream(Uri.parse(it.path)) else FileInputStream(File(it.path))
                inp?.use { i -> c.contentResolver.openOutputStream(t.uri, "wt")?.use { o -> i.copyTo(o) } }
                n++
            } catch (_: Exception) {}
            return@withContext n
        }
        val dir = File(dest).apply { mkdirs() }
        val names = (dir.list() ?: emptyArray()).toHashSet()
        items.map { it ->
            async {
                try {
                    val u = synchronized(names) { uniqueName(names, it.name).also { s -> names.add(s) } }
                    val out = File(dir, u)
                    if (it.isUri || it.path.startsWith("content://")) {
                        c.contentResolver.openInputStream(Uri.parse(it.path))?.use { i -> FileOutputStream(out).use { o -> i.copyTo(o) } } ?: return@async false
                    } else {
                        val src = File(it.path); if (!src.exists()) return@async false
                        FileInputStream(src).channel.use { ic -> FileOutputStream(out).channel.use { oc -> ic.transferTo(0, ic.size(), oc) } }
                    }
                    true
                } catch (_: Exception) { false }
            }
        }.awaitAll().count { it }
    }

    suspend fun moveFilesFast(c: Context, items: List<StickerFileItem>, dest: String): Int = withContext(Dispatchers.IO) {
        if (dest.startsWith("content://")) {
            val n = copyFilesFast(c, items, dest)
            if (n > 0) deleteFiles(c, items)
            return@withContext n
        }
        val dir = File(dest).apply { mkdirs() }
        val names = (dir.list() ?: emptyArray()).toHashSet()
        items.map { it ->
            async {
                try {
                    val u = synchronized(names) { uniqueName(names, it.name).also { s -> names.add(s) } }
                    val out = File(dir, u)
                    if (it.isUri || it.path.startsWith("content://")) {
                        c.contentResolver.openInputStream(Uri.parse(it.path))?.use { i -> FileOutputStream(out).use { o -> i.copyTo(o) } } ?: return@async false
                        DocumentFile.fromSingleUri(c, Uri.parse(it.path))?.delete()
                        return@async true
                    } else {
                        val src = File(it.path); if (!src.exists()) return@async false
                        if (src.renameTo(out)) return@async true
                        FileInputStream(src).channel.use { ic -> FileOutputStream(out).channel.use { oc -> ic.transferTo(0, ic.size(), oc) } }
                        src.delete()
                        true
                    }
                } catch (_: Exception) { false }
            }
        }.awaitAll().count { it }
    }

    suspend fun deleteFiles(c: Context, items: List<StickerFileItem>): Int = withContext(Dispatchers.IO) {
        items.map { it ->
            async {
                try {
                    if (it.isUri || it.path.startsWith("content://")) DocumentFile.fromSingleUri(c, Uri.parse(it.path))?.delete() == true
                    else File(it.path).delete()
                } catch (_: Exception) { false }
            }
        }.awaitAll().count { it }
    }

    fun shareItems(c: Context, items: List<StickerFileItem>) {
        if (items.isEmpty()) return
        val dir = File(c.cacheDir, "share_out").apply { listFiles()?.forEach { it.delete() }; mkdirs() }
        val uris = ArrayList<Uri>()
        for (it in items) try {
            val out = File(dir, it.name)
            if (it.isUri || it.path.startsWith("content://")) c.contentResolver.openInputStream(Uri.parse(it.path))?.use { i -> out.outputStream().use { o -> i.copyTo(o) } }
            else File(it.path).copyTo(out, overwrite = true)
            uris.add(FileProvider.getUriForFile(c, "${c.packageName}.fileprovider", out))
        } catch (_: Exception) {}
        if (uris.isEmpty()) return
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_STREAM, uris.first())
                clipData = ClipData.newUri(c.contentResolver, items.first().name, uris.first())
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "application/json"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                clipData = ClipData.newUri(c.contentResolver, "JSON", uris.first()).apply {
                    for (i in 1 until uris.size) addItem(ClipData.Item(uris[i]))
                }
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        c.startActivity(Intent.createChooser(intent, "مشاركة الملصقات"))
    }

    fun shareRawJsonText(c: Context, name: String, content: String) {
        val dir = File(c.cacheDir, "share_out").apply { mkdirs() }
        val f = File(dir, name.substringAfterLast('/').ifBlank { "edited.json" })
        f.writeText(content, Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(c, "${c.packageName}.fileprovider", f)
        c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(c.contentResolver, f.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, "مشاركة JSON"))
    }

    fun queryDisplayName(c: Context, uri: Uri): String? {
        DocumentFile.fromSingleUri(c, uri)?.name?.takeIf { it.isNotBlank() }?.let { return it }
        return try {
            c.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cur ->
                val idx = cur.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cur.moveToFirst()) cur.getString(idx) else null
            }
        } catch (_: Exception) { uri.lastPathSegment?.substringAfterLast('/') }
    }

    fun uniqueName(existing: Set<String>, req: String): String {
        val clean = req.substringAfterLast('/').substringAfterLast('\\').ifBlank { "sticker.json" }
        if (!existing.contains(clean)) return clean
        val dot = clean.lastIndexOf('.')
        val base = if (dot > 0) clean.substring(0, dot) else clean
        val ext = if (dot > 0) clean.substring(dot) else ""
        var i = 2
        while (existing.contains("$base ($i)$ext")) i++
        return "$base ($i)$ext"
    }
}