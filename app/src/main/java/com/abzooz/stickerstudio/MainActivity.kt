package com.abzooz.stickerstudio

import android.app.Dialog
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import android.util.Base64
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    private lateinit var web: WebView
    private val io = Executors.newSingleThreadExecutor()
    private var pendingOpenUri: Uri? = null
    private var lastOpenedUri: String? = null
    private data class Pending(val method: String, val id: Int, val args: JSONObject)
    private var pending: Pending? = null
    private var imageFileCallback: android.webkit.ValueCallback<Array<Uri>>? = null
    private val imagePicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        imageFileCallback?.onReceiveValue(uri?.let { arrayOf(it) })
        imageFileCallback = null
    }

    private val tgsPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val request = pending
        pending = null
        if (request == null) return@registerForActivityResult
        if (uri == null) {
            fail(request.id, "cancelled")
            return@registerForActivityResult
        }
        io.execute {
            try {
                val folderUri = request.args.optString("folderUri")
                if (folderUri.isBlank()) throw IllegalArgumentException("اختر مجلد الحفظ من الإعدادات أولاً")
                val root = DocumentFile.fromTreeUri(this, Uri.parse(folderUri))
                    ?: throw IllegalStateException("مجلد الحفظ غير متاح")
                val name = queryName(uri) ?: "sticker.tgs"
                if (!name.endsWith(".tgs", true)) throw IllegalArgumentException("اختر ملف TGS فقط")
                val compressed = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IllegalStateException("تعذرت قراءة ملف TGS")
                if (compressed.size > 20 * 1024 * 1024) throw IllegalArgumentException("حجم ملف TGS أكبر من الحد المسموح")
                val jsonText = GZIPInputStream(ByteArrayInputStream(compressed)).bufferedReader(Charsets.UTF_8).use { it.readText() }
                if (jsonText.length > 30 * 1024 * 1024) throw IllegalArgumentException("حجم JSON الناتج أكبر من الحد المسموح")
                val animation = JSONObject(jsonText)
                if (!animation.has("layers") || !animation.has("fr") || !animation.has("ip") || !animation.has("op")) {
                    throw IllegalArgumentException("ملف TGS لا يحتوي بنية Lottie صالحة")
                }
                val outputName = name.substringBeforeLast('.', name) + ".json"
                val saved = writeUnique(root, outputName, jsonText)
                success(request.id, JSONObject().put("name", saved.name ?: outputName))
            } catch (e: Exception) {
                fail(request.id, e.message ?: "تعذر تحويل ملف TGS")
            }
        }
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
                        getSharedPreferences("file_browser", MODE_PRIVATE)
                            .edit().putString("root_uri", uri.toString()).apply()
                        runOnUiThread { showNativeFileBrowser(root, uri, request.id) }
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
                    "moveToFolder" -> {
                        val sourceTree = request.args.optString("sourceTreeUri")
                        if (sourceTree.isNotBlank() && sourceTree == uri.toString()) {
                            throw IllegalArgumentException("اختر مجلداً مختلفاً عن المجلد الأصلي")
                        }
                        val uris = request.args.optJSONArray("uris") ?: JSONArray()
                        val root = DocumentFile.fromTreeUri(this, uri)
                            ?: throw IllegalStateException("تعذر فتح مجلد الوجهة")
                        var count = 0
                        val movedUris = JSONArray()
                        for (i in 0 until uris.length()) {
                            val sourceUri = Uri.parse(uris.optString(i))
                            val name = queryName(sourceUri) ?: "sticker_${i + 1}.json"
                            if (copyInto(sourceUri, root, name)) {
                                val source = DocumentFile.fromSingleUri(this, sourceUri)
                                if (source?.delete() == true) {
                                    count++
                                    movedUris.put(sourceUri.toString())
                                }
                            }
                        }
                        success(request.id, JSONObject().put("count", count).put("uris", movedUris))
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
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    deliverIncomingJson()
                }
            }
            addJavascriptInterface(NativeBridge(), "AndroidApp")
        }
        setContentView(web)
        pendingOpenUri = extractIncomingJsonUri(intent)
        if (savedInstanceState == null) {
            web.loadUrl("file:///android_asset/index.html")
        } else {
            web.restoreState(savedInstanceState)
        }
        onBackPressedDispatcher.addCallback(this) {
            if (::web.isInitialized) {
                web.evaluateJavascript("(function(){return !!(window.__nativeBrowserGoUp&&window.__nativeBrowserGoUp());})()") { value ->
                    if (value != "true") {
                        if (web.canGoBack()) web.goBack() else finish()
                    }
                }
            } else finish()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val incoming = extractIncomingJsonUri(intent)
        if (incoming != null) {
            pendingOpenUri = incoming
            lastOpenedUri = null
            if (::web.isInitialized) deliverIncomingJson()
        }
    }

    private fun extractIncomingJsonUri(source: Intent?): Uri? {
        if (source == null) return null
        val candidates = ArrayList<Uri>()
        source.data?.let { candidates.add(it) }
        source.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let { candidates.add(it) }
        source.clipData?.let { clip ->
            for (index in 0 until clip.itemCount) {
                clip.getItemAt(index).uri?.let { candidates.add(it) }
            }
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            source.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)?.forEach { candidates.add(it) }
        } else {
            @Suppress("DEPRECATION")
            (source.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM))?.forEach { candidates.add(it) }
        }
        return candidates.firstOrNull()
    }

    private fun deliverIncomingJson() {
        val uri = pendingOpenUri ?: return
        if (!::web.isInitialized || lastOpenedUri == uri.toString()) return
        pendingOpenUri = null
        lastOpenedUri = uri.toString()
        io.execute {
            try {
                val name = queryName(uri) ?: "animation.json"
                if (!name.endsWith(".json", ignoreCase = true)) {
                    throw IllegalArgumentException("الملف المحدد ليس ملف JSON")
                }
                val content = contentResolver.openInputStream(uri)?.use { input ->
                    val bytes = input.readBytes()
                    if (bytes.size > 30 * 1024 * 1024) throw IllegalArgumentException("حجم ملف JSON أكبر من الحد المسموح")
                    String(bytes, Charsets.UTF_8)
                } ?: throw IllegalStateException("تعذر قراءة ملف JSON")
                val parsed = JSONObject(content)
                if (!parsed.has("layers") || !parsed.has("fr") || !parsed.has("ip") || !parsed.has("op")) {
                    throw IllegalArgumentException("الملف لا يحتوي بنية Lottie JSON صالحة")
                }
                val quotedContent = JSONObject.quote(content)
                val quotedName = JSONObject.quote(name)
                runOnUiThread {
                    web.evaluateJavascript(
                        "(function(){var n=$quotedName,t=$quotedContent;var f=new File([t],n,{type:'application/json'});if(typeof loadFiles==='function'&&typeof openEditor==='function'){loadFiles([{file:f,name:n,relPath:n,parent:null}],n,null,false);openEditor(0,true);}else{window.__incomingJson={name:n,content:t};}})();",
                        null
                    )
                }
            } catch (e: Exception) {
                lastOpenedUri = null
                runOnUiThread {
                    android.widget.Toast.makeText(this, e.message ?: "تعذر فتح ملف JSON", android.widget.Toast.LENGTH_LONG).show()
                }
            }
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

    private fun showNativeFileBrowser(root: DocumentFile, rootUri: Uri, callbackId: Int) {
        val dialog = Dialog(this)
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density + 0.5f).toInt()
        fun rounded(color: Int, radius: Int, stroke: Int? = null): android.graphics.drawable.GradientDrawable =
            android.graphics.drawable.GradientDrawable().apply {
                setColor(color)
                cornerRadius = dp(radius).toFloat()
                if (stroke != null) setStroke(dp(1), stroke)
            }
        val background = Color.rgb(15, 20, 42)
        val surface = Color.rgb(27, 34, 63)
        val surfaceAlt = Color.rgb(35, 43, 76)
        val accent = Color.rgb(139, 103, 255)
        val textMain = Color.rgb(246, 247, 255)
        val textMuted = Color.rgb(164, 174, 205)
        val stack = arrayListOf(root)
        val pathNames = arrayListOf<String>()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(16))
            setBackgroundColor(background)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val headingColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val eyebrow = TextView(this).apply {
            text = "STICKER STUDIO"
            textSize = 10f
            letterSpacing = 0.16f
            setTextColor(accent)
            setTypeface(typeface, Typeface.BOLD)
        }
        val title = TextView(this).apply {
            text = "متصفح الملفات"
            textSize = 22f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(textMain)
            gravity = Gravity.CENTER_VERTICAL
        }
        headingColumn.addView(eyebrow)
        headingColumn.addView(title)
        val upButton = TextView(this).apply {
            text = "‹"
            textSize = 30f
            gravity = Gravity.CENTER
            setTextColor(textMain)
            this.background = rounded(surfaceAlt, 16)
            isClickable = true
            isFocusable = true
        }
        header.addView(headingColumn, LinearLayout.LayoutParams(0, dp(58), 1f))
        header.addView(upButton, LinearLayout.LayoutParams(dp(48), dp(48)))
        container.addView(header)

        val pathCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            this.background = rounded(surface, 14)
        }
        val pathIcon = TextView(this).apply {
            text = "⌂"
            textSize = 20f
            setTextColor(accent)
            gravity = Gravity.CENTER
        }
        val pathText = TextView(this).apply {
            textSize = 12f
            setTextColor(textMuted)
            maxLines = 2
        }
        pathCard.addView(pathIcon, LinearLayout.LayoutParams(dp(30), dp(30)))
        pathCard.addView(pathText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val pathParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        pathParams.topMargin = dp(18)
        container.addView(pathCard, pathParams)

        val sectionLabel = TextView(this).apply {
            text = "المجلدات والملفات"
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(textMain)
            setPadding(dp(3), dp(20), dp(3), dp(10))
        }
        container.addView(sectionLabel)

        val listFrame = android.widget.FrameLayout(this).apply {
            this.background = rounded(surface, 18)
            clipToOutline = true
        }
        val emptyView = TextView(this).apply {
            text = "هذا المجلد فارغ حالياً"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(textMuted)
        }
        val listView = ListView(this).apply {
            dividerHeight = dp(1)
            divider = android.graphics.drawable.ColorDrawable(Color.rgb(48, 56, 88))
            isFastScrollEnabled = true
            cacheColorHint = Color.TRANSPARENT
            setPadding(dp(8), dp(8), dp(8), dp(8))
            clipToPadding = false
            selector = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        }
        listFrame.addView(listView, android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        listFrame.addView(emptyView, android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        listView.emptyView = emptyView
        container.addView(listFrame, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        val chooseButton = TextView(this).apply {
            text = "اختيار هذا المجلد"
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            this.background = rounded(accent, 18)
            isClickable = true
            isFocusable = true
        }
        val buttonParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56))
        buttonParams.topMargin = dp(16)
        container.addView(chooseButton, buttonParams)

        dialog.setContentView(container)
        dialog.setCancelable(true)
        dialog.setOnCancelListener { fail(callbackId, "cancelled") }
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }

        var visibleEntries = emptyList<DocumentFile>()
        fun finishWith(folder: DocumentFile, files: JSONArray) {
            val result = JSONObject()
                .put("uri", rootUri.toString())
                .put("name", folder.name ?: root.name ?: "مجلد")
                .put("files", files)
            dialog.dismiss()
            success(callbackId, result)
        }
        fun collectJson(folder: DocumentFile, prefix: String, out: JSONArray) {
            folder.listFiles().forEach { child ->
                val name = child.name ?: return@forEach
                if (child.isDirectory) {
                    val next = if (prefix.isEmpty()) name else "$prefix/$name"
                    collectJson(child, next, out)
                } else if (name.endsWith(".json", ignoreCase = true)) {
                    val relative = if (prefix.isEmpty()) name else "$prefix/$name"
                    out.put(JSONObject()
                        .put("uri", child.uri.toString())
                        .put("name", name)
                        .put("relPath", relative)
                        .put("size", child.length())
                        .put("modified", child.lastModified()))
                }
            }
        }
        fun render() {
            val current = stack.last()
            title.text = current.name ?: "مجلد"
            pathText.text = if (pathNames.isEmpty()) root.name ?: "المجلد الرئيسي"
                else (listOf(root.name ?: "المجلد") + pathNames).joinToString("  ›  ")
            upButton.isEnabled = stack.size > 1
            upButton.alpha = if (upButton.isEnabled) 1f else 0.35f
            visibleEntries = current.listFiles()
                .filter { it.isDirectory || (it.isFile && (it.name ?: "").endsWith(".json", true)) }
                .sortedWith(compareBy<DocumentFile>({ !it.isDirectory }, { (it.name ?: "").lowercase() }))
            listView.adapter = object : ArrayAdapter<DocumentFile>(this, 0, visibleEntries) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val item = getItem(position) ?: return TextView(this@MainActivity)
                    val row = (convertView as? LinearLayout) ?: LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(12), dp(8), dp(12), dp(8))
                        this.background = rounded(surfaceAlt, 13)
                    }
                    row.removeAllViews()
                    val icon = TextView(this@MainActivity).apply {
                        text = if (item.isDirectory) "▰" else "▤"
                        textSize = 22f
                        gravity = Gravity.CENTER
                        setTextColor(if (item.isDirectory) accent else Color.rgb(119, 190, 255))
                    }
                    val name = TextView(this@MainActivity).apply {
                        text = item.name ?: "عنصر"
                        textSize = 14f
                        setTextColor(textMain)
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                    }
                    val kind = TextView(this@MainActivity).apply {
                        text = if (item.isDirectory) "مجلد" else "JSON"
                        textSize = 10f
                        setTextColor(textMuted)
                    }
                    val labels = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_VERTICAL
                        addView(name)
                        addView(kind)
                    }
                    row.addView(icon, LinearLayout.LayoutParams(dp(38), dp(44)))
                    row.addView(labels, LinearLayout.LayoutParams(0, dp(48), 1f))
                    val arrow = TextView(this@MainActivity).apply {
                        text = "›"
                        textSize = 22f
                        setTextColor(textMuted)
                        gravity = Gravity.CENTER
                    }
                    row.addView(arrow, LinearLayout.LayoutParams(dp(24), dp(44)))
                    return row
                }
            }
        }
        upButton.setOnClickListener {
            if (stack.size > 1) {
                stack.removeAt(stack.lastIndex)
                if (pathNames.isNotEmpty()) pathNames.removeAt(pathNames.lastIndex)
                render()
            }
        }
        listView.setOnItemClickListener { _, _, position, _ ->
            val selected = visibleEntries.getOrNull(position) ?: return@setOnItemClickListener
            if (selected.isDirectory) {
                stack.add(selected)
                pathNames.add(selected.name ?: "مجلد")
                render()
            } else {
                val fileName = selected.name ?: "sticker.json"
                val relPath = (pathNames + fileName).joinToString("/")
                val files = JSONArray().put(JSONObject()
                    .put("uri", selected.uri.toString())
                    .put("name", fileName)
                    .put("relPath", relPath)
                    .put("size", selected.length())
                    .put("modified", selected.lastModified()))
                finishWith(stack.last(), files)
            }
        }
        chooseButton.setOnClickListener {
            val files = JSONArray()
            collectJson(stack.last(), "", files)
            finishWith(stack.last(), files)
        }
        render()
        dialog.show()
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }
    inner class NativeBridge {
        @JavascriptInterface
        fun call(method: String, callbackId: Int, argsText: String) {
            val args = try { JSONObject(argsText) } catch (_: Exception) { JSONObject() }
            when (method) {
                "pickAndConvertTgs" -> {
                    runOnUiThread {
                        if (pending != null) fail(callbackId, "هناك عملية اختيار ملف قيد التنفيذ")
                        else {
                            pending = Pending(method, callbackId, args)
                            try { tgsPicker.launch(arrayOf("application/octet-stream", "application/gzip", "application/x-gzip", "*/*")) }
                            catch (e: Exception) {
                                pending = null
                                fail(callbackId, e.message ?: "تعذر فتح منتقي ملفات TGS")
                            }
                        }
                    }
                }
                "pickFolder" -> {
                    runOnUiThread {
                        if (pending != null) {
                            fail(callbackId, "هناك عملية اختيار مجلد قيد التنفيذ")
                        } else {
                            val saved = getSharedPreferences("file_browser", MODE_PRIVATE)
                                .getString("root_uri", null)
                            val savedRoot = try {
                                saved?.let { DocumentFile.fromTreeUri(this@MainActivity, Uri.parse(it)) }
                            } catch (_: Exception) { null }
                            if (savedRoot != null && savedRoot.exists() && savedRoot.isDirectory) {
                                showNativeFileBrowser(savedRoot, Uri.parse(saved!!), callbackId)
                            } else {
                                pending = Pending(method, callbackId, args)
                                try { treePicker.launch(null) }
                                catch (e: Exception) {
                                    pending = null
                                    fail(callbackId, e.message ?: "تعذر اختيار مجلد البداية")
                                }
                            }
                        }
                    }
                }
                "pickSaveFolder", "copyToFolder", "moveToFolder", "writeToFolderPicker" -> {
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
                            "listDirectory" -> {
                                val treeUri = Uri.parse(args.getString("treeUri"))
                                val root = DocumentFile.fromTreeUri(this@MainActivity, treeUri)
                                    ?: throw IllegalStateException("المجلد غير متاح")
                                val path = args.optString("path", "")
                                var directory = root
                                if (path.isNotBlank()) {
                                    path.split("/").filter { it.isNotBlank() }.forEach { part ->
                                        directory = directory.findFile(part)?.takeIf { it.isDirectory }
                                            ?: throw IllegalStateException("المجلد غير موجود أو لم يعد متاحاً")
                                    }
                                }
                                val entries = JSONArray()
                                directory.listFiles().sortedWith(compareBy<DocumentFile>({ !it.isDirectory }, { (it.name ?: "").lowercase() })).forEach { child ->
                                    val name = child.name ?: return@forEach
                                    if (child.isDirectory || child.isFile) {
                                        entries.put(JSONObject()
                                            .put("name", name)
                                            .put("uri", child.uri.toString())
                                            .put("directory", child.isDirectory)
                                            .put("size", child.length()))
                                    }
                                }
                                success(callbackId, JSONObject()
                                    .put("name", directory.name ?: "المجلد")
                                    .put("path", path)
                                    .put("entries", entries))
                            }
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
                            "downloadTelegramPack" -> {
                                val mode = args.optString("mode", "json")
                                if (mode == "original") downloadOriginalTelegramPack(callbackId, args.optString("link"), args.optString("token"), args.optString("folderUri"))
                                else downloadTelegramPack(callbackId, args.optString("link"), args.optString("token"), args.optString("folderUri"))
                            }
                            "checkPackHistory" -> checkPackHistory(callbackId, args.optString("folderUri"), args.optString("link"), args.optString("mode", "json"))
                            "savePackHistory" -> savePackHistory(callbackId, args.optString("folderUri"), args.optString("link"), args.optString("mode", "json"))
                            else -> fail(callbackId, "عملية غير مدعومة: " + method)
                        }
                    } catch (e: Exception) {
                        fail(callbackId, e.message ?: "تعذر تنفيذ العملية")
                    }
                }
            }
        }
    }



    private fun historyFile(folderUri: String, mode: String): DocumentFile {
        val root = DocumentFile.fromTreeUri(this, Uri.parse(folderUri))
            ?: throw IllegalStateException("مجلد سجل الحزم غير متاح")
        val fileName = if (mode == "original") "original-packs.txt" else "json-packs.txt"
        return root.findFile(fileName)
            ?: root.createFile("text/plain", fileName)
            ?: throw IllegalStateException("تعذر إنشاء ملف سجل الحزم")
    }

    private fun readHistory(folderUri: String, mode: String): LinkedHashSet<String> {
        val root = DocumentFile.fromTreeUri(this, Uri.parse(folderUri))
            ?: throw IllegalStateException("مجلد سجل الحزم غير متاح")
        val fileName = if (mode == "original") "original-packs.txt" else "json-packs.txt"
        val file = root.findFile(fileName)
        if (file != null) {
            val raw = contentResolver.openInputStream(file.uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            return raw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toCollection(linkedSetOf())
        }
        // ترحيل سجل JSON القديم مرة واحدة إلى TXT مع الاحتفاظ بأسماء الحزم فقط.
        if (mode == "json") {
            val legacy = root.findFile("download-history.json") ?: return linkedSetOf()
            val raw = contentResolver.openInputStream(legacy.uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: "[]"
            val names = linkedSetOf<String>()
            try {
                val oldRecords = JSONArray(raw)
                for (i in 0 until oldRecords.length()) {
                    val record = oldRecords.optJSONObject(i) ?: continue
                    var name = record.optString("packName").trim()
                    if (name.isBlank()) name = record.optString("link").substringAfterLast('/').trim()
                    if (name.matches(Regex("[A-Za-z0-9_]{1,64}"))) names.add(name)
                }
            } catch (_: Exception) {}
            if (names.isNotEmpty()) {
                val migrated = historyFile(folderUri, mode)
                contentResolver.openOutputStream(migrated.uri, "wt")?.bufferedWriter(Charsets.UTF_8)?.use {
                    it.write(names.joinToString("\n", postfix = "\n"))
                } ?: throw IllegalStateException("تعذر ترحيل سجل الحزم القديم")
                legacy.delete()
            }
            return names
        }
        return linkedSetOf()
    }

    private fun parseTelegramPackLink(link: String): Pair<String, String> {
        val raw = link.trim()
        if (raw.isBlank()) throw IllegalArgumentException("رابط حزمة تيليجرام غير صحيح")
        val candidate = if (raw.contains("://")) raw else "https://$raw"
        val uri = Uri.parse(candidate)
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()?.removePrefix("www.")
        if (scheme !in listOf("http", "https") || host !in listOf("t.me", "telegram.me")) {
            throw IllegalArgumentException("رابط حزمة تيليجرام غير صحيح")
        }
        val parts = uri.pathSegments.filter { it.isNotBlank() }
        if (parts.size != 2) throw IllegalArgumentException("رابط حزمة تيليجرام غير صحيح")
        val kind = parts[0].lowercase()
        val packName = parts[1]
        if (kind !in listOf("addstickers", "addemoji") || !packName.matches(Regex("[A-Za-z0-9_]{1,64}"))) {
            throw IllegalArgumentException("رابط حزمة تيليجرام غير صحيح")
        }
        return kind to packName
    }

    private fun normalizedPackLink(link: String): String {
        return try {
            val (kind, packName) = parseTelegramPackLink(link)
            "https://t.me/$kind/$packName"
        } catch (_: Exception) {
            link.trim().lowercase().trimEnd('/')
        }
    }

    private fun checkPackHistory(id: Int, folderUri: String, link: String, mode: String) {
        try {
            if (folderUri.isBlank()) throw IllegalArgumentException("اختر مجلد حفظ سجل الحزم من الإعدادات")
            val (_, packName) = parseTelegramPackLink(link)
            val exists = readHistory(folderUri, mode).contains(packName)
            success(id, JSONObject().put("exists", exists).put("packName", packName))
        } catch (e: Exception) {
            fail(id, e.message ?: "تعذر قراءة سجل الحزم")
        }
    }

    private fun savePackHistory(id: Int, folderUri: String, link: String, mode: String) {
        try {
            if (folderUri.isBlank()) throw IllegalArgumentException("مجلد سجل الحزم غير محدد")
            val (_, packName) = parseTelegramPackLink(link)
            val names = readHistory(folderUri, mode)
            names.add(packName)
            val file = historyFile(folderUri, mode)
            contentResolver.openOutputStream(file.uri, "wt")?.bufferedWriter(Charsets.UTF_8)?.use {
                it.write(names.joinToString("\n", postfix = if (names.isEmpty()) "" else "\n"))
            } ?: throw IllegalStateException("تعذر حفظ سجل الحزم")
            success(id, JSONObject().put("ok", true).put("records", names.size))
        } catch (e: Exception) {
            fail(id, e.message ?: "تعذر حفظ سجل الحزم")
        }
    }

    private fun makeImageAsset(bitmap: Bitmap, assetId: String): JSONObject {
        val size = 512
        val normalized = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        try {
            val scale = minOf(size.toFloat() / bitmap.width, size.toFloat() / bitmap.height)
            val w = bitmap.width * scale
            val h = bitmap.height * scale
            Canvas(normalized).drawBitmap(
                bitmap, null,
                RectF((size - w) / 2f, (size - h) / 2f, (size + w) / 2f, (size + h) / 2f),
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            )
            val png = java.io.ByteArrayOutputStream().use { out ->
                normalized.compress(Bitmap.CompressFormat.PNG, 100, out)
                out.toByteArray()
            }
            return JSONObject()
                .put("id", assetId).put("w", size).put("h", size).put("u", "")
                .put("p", "data:image/png;base64," + Base64.encodeToString(png, Base64.NO_WRAP))
                .put("e", 1)
        } finally {
            normalized.recycle()
        }
    }

    private fun makeImageLayer(name: String, assetId: String, index: Int, ip: Int, op: Int): JSONObject {
        val transform = JSONObject()
            .put("o", JSONObject().put("a", 0).put("k", 100))
            .put("r", JSONObject().put("a", 0).put("k", 0))
            .put("p", JSONObject().put("a", 0).put("k", JSONArray().put(256).put(256).put(0)))
            .put("a", JSONObject().put("a", 0).put("k", JSONArray().put(256).put(256).put(0)))
            .put("s", JSONObject().put("a", 0).put("k", JSONArray().put(100).put(100).put(100)))
        return JSONObject()
            .put("ddd", 0).put("ind", index + 1).put("ty", 2)
            .put("nm", name + " frame " + (index + 1)).put("refId", assetId)
            .put("sr", 1).put("ks", transform).put("ao", 0)
            .put("ip", ip).put("op", op).put("st", 0).put("bm", 0)
    }

    private fun makeImageLottieJson(bitmap: Bitmap, name: String): String {
        val assets = JSONArray().put(makeImageAsset(bitmap, "img_0"))
        val layers = JSONArray().put(makeImageLayer(name, "img_0", 0, 0, 1))
        return JSONObject()
            .put("v", "5.7.4").put("fr", 30).put("ip", 0).put("op", 1)
            .put("w", 512).put("h", 512).put("nm", name).put("ddd", 0)
            .put("assets", assets).put("layers", layers)
            .toString()
    }

    /**
     * Decode WEBP through libwebp so animated WEBP packs retain their frames.
     * The native decoder reuses its output bitmap, so each selected frame is copied
     * before the next decode call.
     */
    private fun makeWebpLottieJson(bytes: ByteArray, name: String): String {
        if (bytes.isEmpty() || bytes.size > 20 * 1024 * 1024) {
            throw IllegalStateException("حجم ملف WEBP غير صالح أو أكبر من 20 ميجابايت")
        }
        val decoder = com.aureusapps.android.webpandroid.decoder.WebPDecoder(this)
        try {
            val buffer = java.nio.ByteBuffer.allocateDirect(bytes.size)
            buffer.put(bytes)
            buffer.flip()
            decoder.setDataBuffer(buffer)
            val info = decoder.decodeInfo()

            if (!info.hasAnimation || info.frameCount <= 1) {
                val frame = decoder.decodeNextFrame().frame
                    ?: throw IllegalStateException("تعذر فك صورة WEBP")
                return makeImageLottieJson(frame, name)
            }

            val fps = 30
            val maxFrames = 90
            val sampleEvery = kotlin.math.ceil(info.frameCount.toDouble() / maxFrames).toInt().coerceAtLeast(1)
            val assets = JSONArray()
            val layers = JSONArray()
            var decodedIndex = 0
            var previousSelectedTimestamp = 0L
            var totalFrames = 0

            while (decoder.hasNextFrame()) {
                val decoded = decoder.decodeNextFrame()
                val frame = decoded.frame
                    ?: throw IllegalStateException("تعذر فك إطار WEBP رقم ${decodedIndex + 1}")
                val timestamp = decoded.timestamp.toLong().coerceAtLeast(0L)
                val keepFrame = decodedIndex % sampleEvery == 0 || decodedIndex == info.frameCount - 1

                if (keepFrame) {
                    val copied = frame.copy(Bitmap.Config.ARGB_8888, false)
                        ?: throw IllegalStateException("تعذر نسخ إطار WEBP رقم ${decodedIndex + 1}")
                    val assetId = "img_${layers.length()}"
                    try {
                        assets.put(makeImageAsset(copied, assetId))
                    } finally {
                        copied.recycle()
                    }

                    val startFrame = kotlin.math.round(previousSelectedTimestamp * fps / 1000.0).toInt()
                    val endFrame = kotlin.math.round(timestamp * fps / 1000.0).toInt().coerceAtLeast(startFrame + 1)
                    layers.put(makeImageLayer(name, assetId, layers.length(), startFrame, endFrame))
                    previousSelectedTimestamp = timestamp
                    totalFrames = endFrame
                }
                decodedIndex++
            }

            if (layers.length() == 0) {
                throw IllegalStateException("لم يتم استخراج إطارات WEBP")
            }

            return JSONObject()
                .put("v", "5.7.4").put("fr", fps).put("ip", 0).put("op", totalFrames.coerceAtLeast(1))
                .put("w", 512).put("h", 512).put("nm", name).put("ddd", 0)
                .put("assets", assets).put("layers", layers)
                .toString()
        } finally {
            decoder.release()
        }
    }

    private fun makeVideoLottieJson(bytes: ByteArray, name: String): String {
        val temp = File.createTempFile("sticker-video-", ".webm", cacheDir)
        var retriever: MediaMetadataRetriever? = null
        try {
            temp.writeBytes(bytes)
            retriever = MediaMetadataRetriever()
            retriever.setDataSource(temp.absolutePath)
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                ?: throw IllegalStateException("تعذر قراءة مدة ملصق WEBM")
            if (duration <= 0) throw IllegalStateException("مدة ملصق WEBM غير صالحة")
            val count = ((duration * 15L + 999L) / 1000L).toInt().coerceIn(1,90)
            val rate = count * 1000f / duration.toFloat()
            val assets = JSONArray()
            val layers = JSONArray()
            for (i in 0 until count) {
                val timeUs = (i.toLong() * duration * 1000L / count) + 1L
                val frame = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                    ?: throw IllegalStateException("تعذر استخراج إطار من ملصق WEBM")
                val size = 512
                val normalized = Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888)
                val scale = minOf(size.toFloat()/frame.width,size.toFloat()/frame.height)
                val w=frame.width*scale; val h=frame.height*scale
                Canvas(normalized).drawBitmap(frame,null,RectF((size-w)/2f,(size-h)/2f,(size+w)/2f,(size+h)/2f),Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
                frame.recycle()
                val png=java.io.ByteArrayOutputStream().use { out -> normalized.compress(Bitmap.CompressFormat.PNG,100,out); out.toByteArray() }
                normalized.recycle()
                val assetId="img_"+i
                assets.put(JSONObject().put("id",assetId).put("w",size).put("h",size).put("u","").put("p","data:image/png;base64,"+Base64.encodeToString(png,Base64.NO_WRAP)).put("e",1))
                val transform=JSONObject()
                    .put("o",JSONObject().put("a",0).put("k",100)).put("r",JSONObject().put("a",0).put("k",0))
                    .put("p",JSONObject().put("a",0).put("k",JSONArray().put(256).put(256).put(0)))
                    .put("a",JSONObject().put("a",0).put("k",JSONArray().put(256).put(256).put(0)))
                    .put("s",JSONObject().put("a",0).put("k",JSONArray().put(100).put(100).put(100)))
                layers.put(JSONObject().put("ddd",0).put("ind",i+1).put("ty",2).put("nm",name+" frame "+(i+1)).put("refId",assetId).put("sr",1).put("ks",transform).put("ao",0).put("ip",i).put("op",i+1).put("st",0).put("bm",0))
            }
            return JSONObject().put("v","5.7.4").put("fr",rate).put("ip",0).put("op",count).put("w",512).put("h",512).put("nm",name).put("ddd",0).put("assets",assets).put("layers",layers).toString()
        } finally {
            try { retriever?.release() } catch (_: Exception) {}
            temp.delete()
        }
    }

    private fun downloadTelegramPack(id: Int, link: String, token: String, folderUri: String) {
        try {
            if (token.isBlank()) throw IllegalArgumentException("أضف رمز التوكن أولاً من الإعدادات")
            if (folderUri.isBlank()) throw IllegalArgumentException("اختر مجلد حفظ الملصقات المحمّلة من الإعدادات")
            val (_, packName) = parseTelegramPackLink(link)
            val root = DocumentFile.fromTreeUri(this, Uri.parse(folderUri))
                ?: throw IllegalStateException("مجلد التحميل غير متاح")
            val safePackName = packName.replace(Regex("[^A-Za-z0-9_-]"), "_")
            val packFolder = root.findFile(safePackName) ?: root.createDirectory(safePackName)
                ?: throw IllegalStateException("تعذر إنشاء مجلد الحزمة")
            fun requestJson(urlText: String): JSONObject {
                val c = URL(urlText).openConnection() as HttpURLConnection
                try {
                    c.connectTimeout = 15000; c.readTimeout = 30000
                    c.requestMethod = "GET"; c.setRequestProperty("User-Agent", "StickerStudio-Android")
                    val code = c.responseCode
                    val stream = if (code in 200..299) c.inputStream else c.errorStream
                    val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                    if (code !in 200..299) throw IllegalStateException("تعذر الاتصال بتيليجرام (HTTP $code)")
                    val json = JSONObject(body)
                    if (!json.optBoolean("ok")) throw IllegalStateException(json.optString("description", "رفض تيليجرام الطلب"))
                    return json
                } finally { c.disconnect() }
            }
            val encodedToken = java.net.URLEncoder.encode(token, "UTF-8")
            val encodedPack = java.net.URLEncoder.encode(packName, "UTF-8")
            progress(id, 1, "جاري جلب بيانات الحزمة...")
            val pack = requestJson("https://api.telegram.org/bot$encodedToken/getStickerSet?name=$encodedPack").getJSONObject("result")
            val stickers = pack.optJSONArray("stickers") ?: JSONArray()
            if (stickers.length() == 0) throw IllegalStateException("حزمة الملصقات فارغة")
            data class Downloaded(val index: Int, val uniqueId: String, val path: String, val temp: File)
            data class DownloadResult(val item: Downloaded?, val error: String?)
            data class ConvertResult(val item: Downloaded, val error: String?)
            val total = stickers.length()
            val temporaryFiles = java.util.Collections.synchronizedList(mutableListOf<File>())
            val downloadExecutor = Executors.newFixedThreadPool(5)
            val convertExecutor = Executors.newFixedThreadPool(5)
            val downloadCompletions = java.util.concurrent.ExecutorCompletionService<DownloadResult>(downloadExecutor)
            val convertCompletions = java.util.concurrent.ExecutorCompletionService<ConvertResult>(convertExecutor)
            var conversionSubmitted = 0
            try {
                // تنزيل حتى 5 ملصقات بالتوازي، وإرسال كل ملصق للتحويل فور اكتمال تنزيله.
                for (i in 0 until total) {
                    downloadCompletions.submit(java.util.concurrent.Callable<DownloadResult> {
                        var temp: File? = null
                        try {
                            val sticker = stickers.getJSONObject(i)
                            val uniqueId = sticker.optString("file_unique_id", "sticker_${i + 1}")
                            val info = requestJson("https://api.telegram.org/bot$encodedToken/getFile?file_id=" +
                                java.net.URLEncoder.encode(sticker.getString("file_id"), "UTF-8")).getJSONObject("result")
                            val remotePath = info.getString("file_path")
                            val tempFile = File.createTempFile("sticker-${i}-", ".bin", cacheDir)
                            temp = tempFile
                            temporaryFiles.add(tempFile)
                            val c = URL("https://api.telegram.org/file/bot$encodedToken/$remotePath").openConnection() as HttpURLConnection
                            try {
                                c.connectTimeout = 15000
                                c.readTimeout = 60000
                                if (c.responseCode !in 200..299) throw IllegalStateException("فشل تنزيل الملصق ${i + 1}")
                                c.inputStream.use { input -> tempFile.outputStream().use { output -> input.copyTo(output) } }
                            } finally { c.disconnect() }
                            DownloadResult(Downloaded(i, uniqueId, remotePath, tempFile), null)
                        } catch (e: Exception) {
                            try { temp?.delete() } catch (_: Exception) {}
                            DownloadResult(null, e.message ?: "فشل تنزيل الملصق ${i + 1}")
                        } })
                    }
                }

                var downloadsDone = 0
                var downloadsFailed = 0
                var conversionsDone = 0
                var conversionsFailed = 0

                repeat(total) {
                    val result = downloadCompletions.take().get()
                    downloadsDone++
                    val item = result.item
                    if (item == null) {
                        downloadsFailed++
                        progress(id, (downloadsDone * 45 / total).coerceAtLeast(1),
                            "سجل التحميل: الملصق — فشل (نجح ${downloadsDone - downloadsFailed}، فشل $downloadsFailed)")
                    } else {
                        progress(id, (downloadsDone * 45 / total).coerceAtLeast(1),
                            "سجل التحميل: الملصق ${item.index + 1}/$total — ${item.uniqueId} — اكتمل (نجح ${downloadsDone - downloadsFailed}، فشل $downloadsFailed)")

                        // التحويل له طابور مستقل وحد أقصى 5 مهام، ولا ينتظر بقية التنزيلات.
                        convertCompletions.submit(java.util.concurrent.Callable<ConvertResult> {
                            try {
                                val bytes = item.temp.readBytes()
                                val jsonText = when {
                                    item.path.endsWith(".tgs", true) ->
                                        GZIPInputStream(ByteArrayInputStream(bytes)).bufferedReader(Charsets.UTF_8).use { it.readText() }
                                    item.path.endsWith(".webp", true) -> makeWebpLottieJson(bytes, item.uniqueId)
                                    item.path.endsWith(".webm", true) -> makeVideoLottieJson(bytes, item.uniqueId)
                                    else -> throw IllegalStateException("صيغة الملصق غير مدعومة: ${item.path.substringAfterLast('.', "unknown")}")
                                }
                                val animation = JSONObject(jsonText)
                                if (!animation.has("layers") || !animation.has("fr") || !animation.has("ip") || !animation.has("op"))
                                    throw IllegalStateException("الملصق ${item.index + 1} لم ينتج Lottie JSON صالحاً")
                                val outputName = item.uniqueId.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".json"
                                synchronized(packFolder) { writeUnique(packFolder, outputName, jsonText) }
                                ConvertResult(item, null)
                            } catch (e: Exception) {
                                ConvertResult(item, e.message ?: "فشل تحويل الملصق")
                            } finally {
                                try { item.temp.delete() } catch (_: Exception) {}
                            }
                        })
                        conversionSubmitted++
                    }
                }

                // ننتظر نتائج التحويل التي بدأت بالفعل، مع استمرار عزل فشل كل ملصق.
                repeat(conversionSubmitted) {
                    val result = convertCompletions.take().get()
                    if (result.error == null) conversionsDone++ else conversionsFailed++
                    progress(id, 50 + ((conversionsDone + conversionsFailed) * 49 / total),
                        "سجل التحويل: الملصق ${result.item.index + 1}/$total — ${result.item.uniqueId} — ${if (result.error == null) "اكتمل" else "فشل"} (نجح $conversionsDone، فشل $conversionsFailed)")
                }

                if (conversionsDone == 0) throw IllegalStateException("فشل تحويل جميع ملصقات الحزمة")
                progress(id, 100, "اكتمل التحويل والحفظ داخل مجلد $safePackName")
                success(id, JSONObject().put("count", conversionsDone).put("failed", conversionsFailed + downloadsFailed)
                    .put("total", total).put("packName", packName))
            } finally {
                downloadExecutor.shutdownNow()
                convertExecutor.shutdownNow()
                temporaryFiles.forEach { try { it.delete() } catch (_: Exception) {} }
            }
        } catch (e: Exception) {
            fail(id, e.message ?: "تعذر تنزيل حزمة تيليجرام")
        }
    }

    private fun downloadOriginalTelegramPack(id: Int, link: String, token: String, folderUri: String) {
        val temporary = java.util.Collections.synchronizedList(mutableListOf<File>())
        try {
            if (token.isBlank()) throw IllegalArgumentException("أضف رمز التوكن أولاً من الإعدادات")
            if (folderUri.isBlank()) throw IllegalArgumentException("اختر مجلد حفظ الحزم الأصلية من الإعدادات")
            val (_, packName) = parseTelegramPackLink(link)
            val root = DocumentFile.fromTreeUri(this, Uri.parse(folderUri))
                ?: throw IllegalStateException("مجلد حفظ الحزم الأصلية غير متاح")
            val packFolder = root.findFile(packName) ?: root.createDirectory(packName)
                ?: throw IllegalStateException("تعذر إنشاء مجلد الحزمة")
            fun requestJson(urlText: String): JSONObject {
                val c = URL(urlText).openConnection() as HttpURLConnection
                try {
                    c.connectTimeout = 15000; c.readTimeout = 30000
                    c.requestMethod = "GET"; c.setRequestProperty("User-Agent", "StickerStudio-Android")
                    val code = c.responseCode
                    val stream = if (code in 200..299) c.inputStream else c.errorStream
                    val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                    if (code !in 200..299) throw IllegalStateException("تعذر الاتصال بتيليجرام (HTTP $code)")
                    val json = JSONObject(body)
                    if (!json.optBoolean("ok")) throw IllegalStateException(json.optString("description", "رفض تيليجرام الطلب"))
                    return json
                } finally { c.disconnect() }
            }
            val encodedToken = java.net.URLEncoder.encode(token, "UTF-8")
            val encodedPack = java.net.URLEncoder.encode(packName, "UTF-8")
            progress(id, 1, "جاري جلب بيانات الحزمة الأصلية...")
            val stickers = requestJson("https://api.telegram.org/bot$encodedToken/getStickerSet?name=$encodedPack")
                .getJSONObject("result").optJSONArray("stickers") ?: JSONArray()
            if (stickers.length() == 0) throw IllegalStateException("حزمة الملصقات فارغة")
            data class OriginalItem(val index: Int, val name: String, val file: File)
            val executor = Executors.newFixedThreadPool(5)
            val futures = (0 until stickers.length()).map { index ->
                executor.submit<OriginalItem> {
                    val sticker = stickers.getJSONObject(index)
                    val name = sticker.optString("file_unique_id", "sticker_${index + 1}")
                    val info = requestJson("https://api.telegram.org/bot$encodedToken/getFile?file_id=" +
                        java.net.URLEncoder.encode(sticker.getString("file_id"), "UTF-8")).getJSONObject("result")
                    val remotePath = info.getString("file_path")
                    val extension = remotePath.substringAfterLast('.', "bin").lowercase().replace(Regex("[^a-z0-9]"), "")
                    val temp = File.createTempFile("original-sticker-", ".tmp", cacheDir)
                    temporary.add(temp)
                    try {
                        val c = URL("https://api.telegram.org/file/bot$encodedToken/$remotePath").openConnection() as HttpURLConnection
                        try {
                            c.connectTimeout = 15000; c.readTimeout = 60000
                            if (c.responseCode !in 200..299) throw IllegalStateException("فشل تنزيل الملف")
                            c.inputStream.use { input -> temp.outputStream().use { output -> input.copyTo(output) } }
                        } finally { c.disconnect() }
                        OriginalItem(index, name.replace(Regex("[^A-Za-z0-9_-]"), "_") + "." + extension, temp)
                    } catch (e: Exception) { temp.delete(); throw e }
                }
            }
            executor.shutdown()
            var successCount = 0
            var failedCount = 0
            futures.forEachIndexed { index, future ->
                val label = stickers.optJSONObject(index)?.optString("file_unique_id", "sticker_${index + 1}") ?: "sticker_${index + 1}"
                try {
                    val item = future.get()
                    val mime = when (item.name.substringAfterLast('.').lowercase()) {
                        "webp" -> "image/webp"; "webm" -> "video/webm"; "tgs" -> "application/gzip"; else -> "application/octet-stream"
                    }
                    val output = packFolder.createFile(mime, item.name)
                        ?: throw IllegalStateException("تعذر حفظ الملف الأصلي")
                    contentResolver.openOutputStream(output.uri, "wt")?.use { out -> item.file.inputStream().use { it.copyTo(out) } }
                        ?: throw IllegalStateException("تعذر كتابة الملف الأصلي")
                    successCount++
                    progress(id, successCount * 100 / stickers.length(), "سجل التحميل: الملف — $label — اكتمل (نجح $successCount، فشل $failedCount)")
                } catch (_: Exception) {
                    failedCount++
                    progress(id, (index + 1) * 100 / stickers.length(), "سجل التحميل: الملف — $label — فشل (نجح $successCount، فشل $failedCount)")
                }
            }
            if (successCount == 0) throw IllegalStateException("فشل تنزيل جميع ملفات الحزمة الأصلية")
            progress(id, 100, "اكتمل تحميل الحزمة الأصلية داخل مجلد $packName")
            success(id, JSONObject().put("count", successCount).put("failed", failedCount)
                .put("total", stickers.length()).put("packName", packName))
        } catch (e: Exception) {
            fail(id, e.message ?: "تعذر تحميل الحزمة الأصلية")
        } finally {
            temporary.forEach { try { it.delete() } catch (_: Exception) {} }
        }
    }

    private fun progress(id: Int, percent: Int, message: String) {
        val safe = JSONObject.quote(message)
        runOnUiThread { web.evaluateJavascript("window.__nativeProgress(" + id + "," + percent + "," + safe + ");", null) }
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
        DocumentFile.fromSingleUri(this, uri)?.name?.takeIf { it.isNotBlank() }?.let { return it }
        return try {
            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (index >= 0 && cursor.moveToFirst()) cursor.getString(index)?.takeIf { it.isNotBlank() } else null
            } ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        }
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
