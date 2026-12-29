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

object FileOperations {

    suspend fun listJsonFiles(c: Context, pathOrUri: String): List<StickerFileItem> = withContext(Dispatchers.IO) {
        if (pathOrUri.startsWith("content://")) {
            val root = DocumentFile.fromTreeUri(c, Uri.parse(pathOrUri)) ?: return@withContext emptyList()
            val out = mutableListOf<StickerFileItem>()
            fun walkDoc(d: DocumentFile) {
                for (ch in d.listFiles()) {
                    val nm = ch.name ?: continue
                    if (ch.isDirectory) {
                        walkDoc(ch)
                    } else if (nm.endsWith(".json", ignoreCase = true)) {
                        out.add(StickerFileItem(nm, ch.uri.toString(), true, ch.length(), ch.lastModified()))
                    }
                }
            }
            walkDoc(root)
            return@withContext out
        }

        val root = File(pathOrUri)
        if (!root.exists() || !root.isDirectory) return@withContext emptyList()
        val out = mutableListOf<StickerFileItem>()
        fun walk(d: File) {
            // التحقق الفعلي والتأكد من وجود الملفات حصرياً لتفادي أي كاش قديم
            d.listFiles()?.filter { it.exists() }?.forEach { f ->
                if (f.isDirectory) {
                    walk(f)
                } else if (f.name.endsWith(".json", ignoreCase = true)) {
                    out.add(StickerFileItem(f.name, f.absolutePath, false, f.length(), f.lastModified()))
                }
            }
        }
        walk(root)
        out
    }

    suspend fun readText(c: Context, item: StickerFileItem): String? = withContext(Dispatchers.IO) {
        try {
            if (item.isUri || item.path.startsWith("content://")) {
                c.contentResolver.openInputStream(Uri.parse(item.path))?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            } else {
                val f = File(item.path)
                if (f.exists()) f.readText(Charsets.UTF_8) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun writeText(c: Context, pathOrUri: String, content: String): Boolean = withContext(Dispatchers.IO) {
        try {
            if (pathOrUri.startsWith("content://")) {
                c.contentResolver.openOutputStream(Uri.parse(pathOrUri), "wt")?.bufferedWriter(Charsets.UTF_8)?.use { it.write(content) }
            } else {
                File(pathOrUri).writeText(content, Charsets.UTF_8)
            }
            true
        } catch (_: Exception) {
            false
        }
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
        } catch (_: Exception) {
            null
        }
    }

    suspend fun copyFilesFast(c: Context, items: List<StickerFileItem>, dest: String): Int = withContext(Dispatchers.IO) {
        if (dest.startsWith("content://")) {
            val root = DocumentFile.fromTreeUri(c, Uri.parse(dest)) ?: return@withContext 0
            val names = root.listFiles().mapNotNull { it.name }.toMutableSet()
            var n = 0
            for (it in items) {
                try {
                    val u = uniqueName(names, it.name)
                    names.add(u)
                    val t = root.createFile("application/json", u) ?: continue
                    val inp = if (it.isUri || it.path.startsWith("content://")) {
                        c.contentResolver.openInputStream(Uri.parse(it.path))
                    } else {
                        FileInputStream(File(it.path))
                    }
                    inp?.use { i ->
                        c.contentResolver.openOutputStream(t.uri, "wt")?.use { o -> i.copyTo(o) }
                    }
                    n++
                } catch (_: Exception) {}
            }
            return@withContext n
        }

        val dir = File(dest).apply { mkdirs() }
        val names = (dir.list() ?: emptyArray()).toHashSet()
        items.map { item ->
            async {
                try {
                    val u = synchronized(names) { uniqueName(names, item.name).also { s -> names.add(s) } }
                    val out = File(dir, u)
                    if (item.isUri || item.path.startsWith("content://")) {
                        c.contentResolver.openInputStream(Uri.parse(item.path))?.use { i ->
                            FileOutputStream(out).use { o -> i.copyTo(o) }
                        } ?: return@async false
                    } else {
                        val src = File(item.path)
                        if (!src.exists()) return@async false
                        FileInputStream(src).channel.use { ic ->
                            FileOutputStream(out).channel.use { oc ->
                                ic.transferTo(0, ic.size(), oc)
                            }
                        }
                    }
                    true
                } catch (_: Exception) {
                    false
                }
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
        items.map { item ->
            async {
                try {
                    val u = synchronized(names) { uniqueName(names, item.name).also { s -> names.add(s) } }
                    val out = File(dir, u)
                    if (item.isUri || item.path.startsWith("content://")) {
                        c.contentResolver.openInputStream(Uri.parse(item.path))?.use { i ->
                            FileOutputStream(out).use { o -> i.copyTo(o) }
                        } ?: return@async false
                        DocumentFile.fromSingleUri(c, Uri.parse(item.path))?.delete()
                        return@async true
                    } else {
                        val src = File(item.path)
                        if (!src.exists()) return@async false
                        if (src.renameTo(out)) return@async true
                        FileInputStream(src).channel.use { ic ->
                            FileOutputStream(out).channel.use { oc ->
                                ic.transferTo(0, ic.size(), oc)
                            }
                        }
                        src.delete()
                        true
                    }
                } catch (_: Exception) {
                    false
                }
            }
        }.awaitAll().count { it }
    }

    suspend fun deleteFiles(c: Context, items: List<StickerFileItem>): Int = withContext(Dispatchers.IO) {
        items.map { item ->
            async {
                try {
                    if (item.isUri || item.path.startsWith("content://")) {
                        DocumentFile.fromSingleUri(c, Uri.parse(item.path))?.delete() == true
                    } else {
                        File(item.path).delete()
                    }
                } catch (_: Exception) {
                    false
                }
            }
        }.awaitAll().count { it }
    }

    fun shareItems(c: Context, items: List<StickerFileItem>) {
        if (items.isEmpty()) return
        val dir = File(c.cacheDir, "share_out").apply {
            listFiles()?.forEach { it.delete() }
            mkdirs()
        }
        val uris = ArrayList<Uri>()
        for (it in items) {
            try {
                val out = File(dir, it.name)
                if (it.isUri || it.path.startsWith("content://")) {
                    c.contentResolver.openInputStream(Uri.parse(it.path))?.use { i ->
                        out.outputStream().use { o -> i.copyTo(o) }
                    }
                } else {
                    File(itemPathSafe(it.path)).copyTo(out, overwrite = true)
                }
                uris.add(FileProvider.getUriForFile(c, "${c.packageName}.fileprovider", out))
            } catch (_: Exception) {}
        }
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

    private fun itemPathSafe(p: String): File {
        val f = File(p)
        if (!f.exists()) throw IllegalStateException("الملف غير موجود")
        return f
    }

    fun shareRawJsonText(c: Context, name: String, content: String) {
        val dir = File(c.cacheDir, "share_out").apply { mkdirs() }
        val f = File(dir, name.substringAfterLast('/').ifBlank { "edited.json" })
        f.writeText(content, Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(c, "${c.packageName}.fileprovider", f)
        c.startActivity(
            Intent.createChooser(
                Intent(Intent.ACTION_SEND).apply {
                    type = "application/json"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    clipData = ClipData.newUri(c.contentResolver, f.name, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                },
                "مشاركة JSON"
            )
        )
    }

    fun queryDisplayName(c: Context, uri: Uri): String? {
        DocumentFile.fromSingleUri(c, uri)?.name?.takeIf { it.isNotBlank() }?.let { return it }
        return try {
            c.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cur ->
                val idx = cur.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cur.moveToFirst()) cur.getString(idx) else null
            }
        } catch (_: Exception) {
            uri.lastPathSegment?.substringAfterLast('/')
        }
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