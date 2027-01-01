package com.abzooz.stickerstudio

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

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

    fun getWebpQuality(c: Context) = sp(c).getInt("webp_quality", 45).coerceIn(10, 95)
    fun setWebpQuality(c: Context, v: Int) = sp(c).edit().putInt("webp_quality", v).apply()

    fun getWebpFps(c: Context) = sp(c).getInt("webp_fps", 18).coerceIn(8, 30)
    fun setWebpFps(c: Context, v: Int) = sp(c).edit().putInt("webp_fps", v).apply()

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
                val isUri = o.optBoolean("isUri")
                if (p.isNotBlank()) {
                    if (isUri || File(p).exists()) {
                        out.add(StickerFileItem(o.optString("name"), p, isUri, o.optLong("size"), o.optLong("modified"), o.optString("folderLabel")))
                    }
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

    fun getFavoriteFolders(c: Context): List<String> {
        val set = sp(c).getStringSet("fav_folders", emptySet()) ?: emptySet()
        return set.filter { it.startsWith("content://") || File(it).exists() }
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