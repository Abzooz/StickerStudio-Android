package com.abzooz.stickerstudio

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    private lateinit var web: WebView
    private val io = Executors.newSingleThreadExecutor()
    private data class Pending(val method: String, val id: Int, val args: JSONObject)
    private var pending: Pending? = null
    private var imageFileCallback: android.webkit.ValueCallback<Array<Uri>>? = null
    private val imagePicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        imageFileCallback?.onReceiveValue(uri?.let { arrayOf(it) })
        imageFileCallback = null
    }

    private val treePicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val request = pending
        pending = null
        if (request == null) return@registerForActivityResult
        if (uri == null) {
            fail(request.id, "cancelled")
            return@registerForActivityResult
        }
        try {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (_: Exception) {}
        io.execute {
            try {
                when (request.method) {
                    "pickFolder" -> {
                        val root = DocumentFile.fromTreeUri(this, uri)
                            ?: throw IllegalStateException("تعذر فتح المجلد")
                        val result = JSONObject()
                            .put("uri", uri.toString())
                            .put("name", root.name ?: "مجلد")
                            .put("files", listJson(root))
                        success(request.id, result)
                    }
                    "pickSaveFolder" -> {
                        val root = DocumentFile.fromTreeUri(this, uri)
                            ?: throw IllegalStateException("تعذر فتح مجلد الحفظ")
                        success(request.id, JSONObject()
                            .put("uri", uri.toString())
                            .put("name", root.name ?: "مجلد الحفظ"))
                    }
                    "copyToFolder" -> {
                        val uris = request.args.optJSONArray("uris") ?: JSONArray()
                        val root = DocumentFile.fromTreeUri(this, uri)
                            ?: throw IllegalStateException("تعذر فتح مجلد الوجهة")
                        var count = 0
                        for (i in 0 until uris.length()) {
                            val source = Uri.parse(uris.optString(i))
                            val name = queryName(source) ?: "sticker_${i + 1}.json"
                            if (copyInto(source, root, name)) count++
                        }
                        success(request.id, JSONObject().put("count", count))
                    }
                    "writeToFolderPicker" -> {
                        val root = DocumentFile.fromTreeUri(this, uri)
                            ?: throw IllegalStateException("تعذر فتح مجلد الحفظ")
                        val name = request.args.optString("name", "edited.json")
                        val content = request.args.optString("content", "")
                        val created = writeUnique(root, name, content)
                        success(request.id, JSONObject().put("name", created.name ?: name))
                    }
                }
            } catch (e: Exception) {
                fail(request.id, e.message ?: "حدث خطأ أثناء تنفيذ العملية")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.allowFileAccess = true
            settings.allowContentAccess = true
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.mediaPlaybackRequiresUserGesture = false
            webChromeClient = object : WebChromeClient() {
                override fun onShowFileChooser(
                    webView: WebView?,
                    filePathCallback: android.webkit.ValueCallback<Array<Uri>>?,
                    fileChooserParams: FileChooserParams?
                ): Boolean {
                    if (imageFileCallback != null) return false
                    imageFileCallback = filePathCallback
                    imagePicker.launch("image/*")
                    return true
                }
            }
            webViewClient = WebViewClient()
            addJavascriptInterface(NativeBridge(), "AndroidApp")
        }
        setContentView(web)
        if (savedInstanceState == null) {
            web.loadUrl("file:///android_asset/index.html")
        } else {
            web.restoreState(savedInstanceState)
        }
        onBackPressedDispatcher.addCallback(this) {
            if (::web.isInitialized && web.canGoBack()) web.goBack() else finish()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (::web.isInitialized) web.saveState(outState)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        if (::web.isInitialized) {
            web.removeJavascriptInterface("AndroidApp")
            web.destroy()
        }
        io.shutdown()
        super.onDestroy()
    }

    inner class NativeBridge {
        @JavascriptInterface
        fun call(method: String, callbackId: Int, argsText: String) {
            val args = try { JSONObject(argsText) } catch (_: Exception) { JSONObject() }
            when (method) {
                "pickFolder", "pickSaveFolder", "copyToFolder", "writeToFolderPicker" -> {
                    runOnUiThread {
                        if (pending != null) {
                            fail(callbackId, "هناك عملية اختيار مجلد قيد التنفيذ")
                        } else {
                            pending = Pending(method, callbackId, args)
                            try { treePicker.launch(null) }
                            catch (e: Exception) {
                                pending = null
                                fail(callbackId, e.message ?: "تعذر فتح منتقي المجلدات")
                            }
                        }
                    }
                }
                else -> io.execute {
                    try {
                        when (method) {
                            "listTree" -> {
                                val uri = Uri.parse(args.getString("uri"))
                                val root = DocumentFile.fromTreeUri(this@MainActivity, uri)
                                    ?: throw IllegalStateException("المجلد غير متاح")
                                success(callbackId, JSONObject()
                                    .put("uri", uri.toString())
                                    .put("name", root.name ?: "مجلد")
                                    .put("files", listJson(root)))
                            }
                            "readText" -> {
                                val uri = Uri.parse(args.getString("uri"))
                                val value = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                                    ?: throw IllegalStateException("تعذر قراءة الملف")
                                success(callbackId, value)
                            }
                            "writeText" -> {
                                val uri = Uri.parse(args.getString("uri"))
                                val content = args.optString("content", "")
                                contentResolver.openOutputStream(uri, "wt")?.bufferedWriter(Charsets.UTF_8)?.use { it.write(content) }
                                    ?: throw IllegalStateException("تعذر الكتابة في الملف")
                                success(callbackId, JSONObject().put("ok", true))
                            }
                            "writeToFolder" -> {
                                val folderUri = Uri.parse(args.getString("folderUri"))
                                val root = DocumentFile.fromTreeUri(this@MainActivity, folderUri)
                                    ?: throw IllegalStateException("مجلد الحفظ غير متاح")
                                val file = writeUnique(root, args.optString("name", "edited.json"), args.optString("content", ""))
                                success(callbackId, JSONObject().put("name", file.name ?: "edited.json"))
                            }
                            "deleteFiles" -> {
                                val uris = args.optJSONArray("uris") ?: JSONArray()
                                var count = 0
                                for (i in 0 until uris.length()) {
                                    val file = DocumentFile.fromSingleUri(this@MainActivity, Uri.parse(uris.optString(i)))
                                    if (file?.delete() == true) count++
                                }
                                success(callbackId, JSONObject().put("count", count))
                            }
                            "shareFiles" -> shareFiles(callbackId, args.optJSONArray("uris") ?: JSONArray())
                            "shareTextFile" -> shareTextFile(callbackId, args.optString("name", "edited.json"), args.optString("content", ""))
                            else -> fail(callbackId, "عملية غير مدعومة: " + method)
                        }
                    } catch (e: Exception) {
                        fail(callbackId, e.message ?: "تعذر تنفيذ العملية")
                    }
                }
            }
        }
    }

    private fun listJson(root: DocumentFile): JSONArray {
        val result = JSONArray()
        fun walk(dir: DocumentFile, prefix: String) {
            dir.listFiles().forEach { child ->
                val name = child.name ?: return@forEach
                if (child.isDirectory) {
                    walk(child, if (prefix.isEmpty()) name else "$prefix/$name")
                } else if (name.endsWith(".json", ignoreCase = true)) {
                    val relative = if (prefix.isEmpty()) name else "$prefix/$name"
                    result.put(JSONObject()
                        .put("uri", child.uri.toString())
                        .put("name", name)
                        .put("relPath", relative)
                        .put("size", child.length())
                        .put("modified", child.lastModified()))
                }
            }
        }
        walk(root, "")
        return result
    }

    private fun queryName(uri: Uri): String? {
        return DocumentFile.fromSingleUri(this, uri)?.name
    }

    private fun copyInto(sourceUri: Uri, destination: DocumentFile, requestedName: String): Boolean {
        val source = contentResolver.openInputStream(sourceUri) ?: return false
        val name = uniqueName(destination, requestedName)
        val target = destination.createFile("application/json", name) ?: return false
        source.use { input ->
            contentResolver.openOutputStream(target.uri, "wt")?.use { output -> input.copyTo(output) }
                ?: return false
        }
        return true
    }

    private fun writeUnique(folder: DocumentFile, requestedName: String, content: String): DocumentFile {
        val name = uniqueName(folder, requestedName)
        val file = folder.createFile("application/json", name)
            ?: throw IllegalStateException("تعذر إنشاء الملف")
        contentResolver.openOutputStream(file.uri, "wt")?.bufferedWriter(Charsets.UTF_8)?.use { it.write(content) }
            ?: throw IllegalStateException("تعذر حفظ الملف")
        return file
    }

    private fun uniqueName(folder: DocumentFile, requested: String): String {
        val clean = requested.substringAfterLast('/').substringAfterLast('\\').ifBlank { "edited.json" }
        if (folder.findFile(clean) == null) return clean
        val dot = clean.lastIndexOf('.')
        val base = if (dot > 0) clean.substring(0, dot) else clean
        val ext = if (dot > 0) clean.substring(dot) else ""
        var index = 2
        while (folder.findFile("$base ($index)$ext") != null) index++
        return "$base ($index)$ext"
    }

    private fun shareFiles(id: Int, uris: JSONArray) {
        val list = ArrayList<Uri>()
        for (i in 0 until uris.length()) list.add(Uri.parse(uris.optString(i)))
        if (list.isEmpty()) throw IllegalArgumentException("لا توجد ملفات للمشاركة")
        runOnUiThread {
            try {
                val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                    type = "application/json"
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, list)
                    clipData = ClipData.newUri(contentResolver, "JSON files", list.first()).also { clip ->
                        for (i in 1 until list.size) clip.addItem(ClipData.Item(list[i]))
                    }
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(intent, "مشاركة الملفات"))
                success(id, JSONObject().put("ok", true))
            } catch (e: Exception) { fail(id, e.message ?: "تعذرت المشاركة") }
        }
    }

    private fun shareTextFile(id: Int, requestedName: String, content: String) {
        runOnUiThread {
            try {
                val safeName = requestedName.substringAfterLast('/').ifBlank { "edited.json" }
                val file = File(cacheDir, safeName)
                file.writeText(content, Charsets.UTF_8)
                val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/json"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, safeName)
                    clipData = ClipData.newUri(contentResolver, safeName, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(intent, "مشاركة JSON"))
                success(id, JSONObject().put("ok", true))
            } catch (e: Exception) { fail(id, e.message ?: "تعذرت مشاركة الملف") }
        }
    }

    private fun success(id: Int, value: Any) {
        val payload = when (value) {
            is JSONObject, is JSONArray -> value.toString()
            is String -> JSONObject.quote(value)
            else -> JSONObject.wrap(value).toString()
        }
        val quoted = JSONObject.quote(payload)
        runOnUiThread { web.evaluateJavascript("window.__nativeResult($id,true,$quoted);", null) }
    }

    private fun fail(id: Int, message: String) {
        val quoted = JSONObject.quote(message)
        runOnUiThread { web.evaluateJavascript("window.__nativeResult($id,false,$quoted);", null) }
    }
}
