package com.abzooz.stickerstudio

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.documentfile.provider.DocumentFile
import com.airbnb.lottie.LottieAnimationView
import com.airbnb.lottie.LottieCompositionFactory
import org.json.JSONObject
import java.io.FileNotFoundException

data class StickerFile(val doc: DocumentFile, val name: String, val relativePath: String)

class MainActivity : ComponentActivity() {
    private var folderCallback: ((Uri?) -> Unit)? = null
    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        folderCallback?.invoke(uri)
        folderCallback = null
    }
    fun chooseFolder(callback: (Uri?) -> Unit) { folderCallback = callback; folderPicker.launch(null) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("sticker_studio", MODE_PRIVATE)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                StickerStudioApp(
                    initialUri = prefs.getString("folder_uri", null)?.let(Uri::parse),
                    initialSaveUri = prefs.getString("save_folder_uri", null)?.let(Uri::parse),
                    onFolderChosen = { uri -> prefs.edit().putString("folder_uri", uri.toString()).apply() },
                    onSaveFolderChosen = { uri -> prefs.edit().putString("save_folder_uri", uri.toString()).apply() },
                    onPickFolder = { chooseFolder(it) }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun StickerStudioApp(
    initialUri: Uri?,
    initialSaveUri: Uri?,
    onFolderChosen: (Uri) -> Unit,
    onSaveFolderChosen: (Uri) -> Unit,
    onPickFolder: (((Uri?) -> Unit) -> Unit)
) {
    val context = LocalContext.current
    var rootUri by remember { mutableStateOf(initialUri) }
    var files by remember { mutableStateOf<List<StickerFile>>(emptyList()) }
    var current by remember { mutableStateOf<StickerFile?>(null) }
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf("name") }
    var favorites by remember { mutableStateOf(setOf<String>()) }
    var favoritesOnly by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var selectionMode by remember { mutableStateOf(false) }
    var editorMode by remember { mutableStateOf(false) }
    var jsonText by remember { mutableStateOf("") }
    var editedJson by remember { mutableStateOf<JSONObject?>(null) }
    var status by remember { mutableStateOf("اختر مجلد الملصقات لبدء الاستعراض") }
    var saveUri by remember { mutableStateOf(initialSaveUri) }
    var settingsMode by remember { mutableStateOf(false) }

    fun scan(uri: Uri) {
        val root = DocumentFile.fromTreeUri(context, uri)
        val found = mutableListOf<StickerFile>()
        fun walk(dir: DocumentFile, prefix: String) {
            dir.listFiles().forEach { f ->
                if (f.isDirectory) walk(f, prefix + f.name.orEmpty() + "/")
                else if (f.name?.endsWith(".json", true) == true)
                    found += StickerFile(f, f.name ?: "sticker.json", prefix + (f.name ?: ""))
            }
        }
        if (root != null) {
            walk(root, "")
            files = found.sortedBy { it.name.lowercase() }
            status = "تم العثور على ${files.size} ملف JSON"
        } else status = "تعذر فتح المجلد"
    }

    LaunchedEffect(rootUri) { rootUri?.let(::scan) }

    fun readSticker(file: StickerFile): String = context.contentResolver.openInputStream(file.doc.uri)?.bufferedReader()?.use { it.readText() } ?: "{}"
    fun saveText(uri: Uri, name: String, content: String) {
        val folder = DocumentFile.fromTreeUri(context, uri) ?: return
        val target = folder.findFile(name) ?: folder.createFile("application/json", name)
        target?.let { context.contentResolver.openOutputStream(it.uri, "wt")?.bufferedWriter()?.use { w -> w.write(content) } }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (settingsMode) "الإعدادات" else if (editorMode) "محرر الملصق" else current?.name ?: "Sticker Studio") },
                navigationIcon = {
                    if (current != null || editorMode || settingsMode) IconButton(onClick = {
                        when { settingsMode -> settingsMode = false; editorMode -> editorMode = false; else -> current = null }
                    }) { Icon(Icons.Default.ArrowBack, contentDescription = "رجوع") }
                },
                actions = {
                    if (current == null && !editorMode && !settingsMode) {
                        IconButton(onClick = { settingsMode = true }) { Icon(Icons.Default.Settings, contentDescription = "الإعدادات") }
                        IconButton(onClick = { favoritesOnly = !favoritesOnly }) {
                            Icon(if (favoritesOnly) Icons.Default.Favorite else Icons.Default.FavoriteBorder, contentDescription = "المفضلة")
                        }
                        IconButton(onClick = { selectionMode = !selectionMode; selected = emptySet() }) {
                            Icon(Icons.Default.Checklist, contentDescription = "تحديد متعدد")
                        }
                    }
                }
            )
        },
        floatingActionButton = {
            if (current == null && !editorMode) FloatingActionButton(onClick = { onPickFolder { uri ->
                if (uri != null) { rootUri = uri; onFolderChosen(uri) }
            } }) { Icon(Icons.Default.FolderOpen, contentDescription = "فتح مجلد") }
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().padding(12.dp)) {
            if (settingsMode) {
                Text("مجلد الملصقات", style = MaterialTheme.typography.titleMedium)
                Text(rootUri?.toString() ?: "لم يتم اختيار مجلد", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { onPickFolder { uri -> if (uri != null) { rootUri = uri; onFolderChosen(uri) } } }, Modifier.fillMaxWidth()) { Icon(Icons.Default.FolderOpen, null); Text("اختيار مجلد الملصقات") }
                Spacer(Modifier.height(20.dp))
                Text("مجلد حفظ التعديلات", style = MaterialTheme.typography.titleMedium)
                Text(saveUri?.toString() ?: "لم يتم اختيار مجلد حفظ مستقل", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { onPickFolder { uri -> if (uri != null) { saveUri = uri; onSaveFolderChosen(uri) } } }, Modifier.fillMaxWidth()) { Icon(Icons.Default.Save, null); Text("اختيار مجلد الحفظ") }
                Text("يتم حفظ الاختيار تلقائياً ويظل محفوظاً بعد إغلاق التطبيق.", style = MaterialTheme.typography.bodySmall)
            } else if (editorMode && current != null) {
                EditorPanel(
                    file = current!!,
                    jsonText = jsonText,
                    onJsonChange = { jsonText = it; runCatching { editedJson = JSONObject(it) } },
                    onSaveOriginal = {
                        runCatching {
                            context.contentResolver.openOutputStream(current!!.doc.uri, "wt")!!.bufferedWriter().use { it.write(jsonText) }
                            status = "تم حفظ التعديلات في الملف الأصلي"
                            scan(rootUri!!)
                        }.onFailure { status = "تعذر حفظ الملف الأصلي: ${it.message ?: "خطأ في الكتابة"}" }
                    },
                    onSaveCopy = {
                        val target = saveUri ?: rootUri
                        if (target != null) {
                            runCatching { saveText(target, "edited_" + current!!.name, jsonText); status = "تم حفظ نسخة معدّلة" }
                                .onFailure { status = "تعذر حفظ النسخة: ${it.message}" }
                        } else status = "اختر مجلد الحفظ من الإعدادات أولاً"
                    },
                    onShare = {
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_SUBJECT, "edited_${current!!.name}")
                            .putExtra(Intent.EXTRA_TEXT, jsonText)
                        context.startActivity(Intent.createChooser(send, "مشاركة JSON المعدّل"))
                    },
                    onChooseSave = { onPickFolder { if (it != null) { saveUri = it; onSaveFolderChosen(it) } } }
                )
            } else if (current != null) {
                Text(current!!.relativePath, style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.height(12.dp))
                LottiePreview(current!!.doc.uri)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        jsonText = runCatching { readSticker(current!!) }.getOrDefault("{}")
                        editedJson = runCatching { JSONObject(jsonText) }.getOrNull()
                        editorMode = true
                    }) { Icon(Icons.Default.Edit, null); Text("تحرير") }
                    OutlinedButton(onClick = {
                        val key = current!!.relativePath
                        favorites = if (key in favorites) favorites - key else favorites + key
                    }) { Icon(Icons.Default.Favorite, null); Text("المفضلة") }
                    OutlinedButton(onClick = {
                        val send = Intent(Intent.ACTION_SEND).setType("application/json")
                            .putExtra(Intent.EXTRA_STREAM, current!!.doc.uri)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        context.startActivity(Intent.createChooser(send, "مشاركة JSON"))
                    }) { Icon(Icons.Default.Share, null); Text("مشاركة") }
                }
            } else {
                OutlinedButton(onClick = { onPickFolder { uri -> if (uri != null) { rootUri = uri; onFolderChosen(uri) } } }, Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.FolderOpen, null); Text("فتح مجلد الملصقات")
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("بحث عن ملصق") }, singleLine = true)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(status, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { sort = if (sort == "name") "date" else "name"; files = if (sort == "name") files.sortedBy { it.name.lowercase() } else files.sortedByDescending { it.doc.lastModified() } }) { Text("ترتيب: $sort") }
                }
                val shown = files.filter { it.name.contains(query, true) && (!favoritesOnly || it.relativePath in favorites) }
                LazyVerticalGrid(columns = GridCells.Adaptive(112.dp), contentPadding = PaddingValues(4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(shown, key = { it.relativePath }) { item ->
                        val isSelected = item.relativePath in selected
                        Card(
                            modifier = Modifier.fillMaxWidth().clickable {
                                if (selectionMode) selected = if (isSelected) selected - item.relativePath else selected + item.relativePath
                                else current = item
                            },
                            colors = CardDefaults.cardColors(containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Column(Modifier.padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(Icons.Default.Animation, null, Modifier.size(42.dp))
                                Text(item.name, maxLines = 2, style = MaterialTheme.typography.labelMedium)
                                Text(item.relativePath.substringBeforeLast("/", ""), maxLines = 1, style = MaterialTheme.typography.labelSmall)
                                if (item.relativePath in favorites) Icon(Icons.Default.Favorite, null, tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
                if (selectionMode && selected.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("${selected.size} محدد")
                        TextButton(onClick = { favorites = favorites + selected }) { Text("إضافة للمفضلة") }
                        TextButton(onClick = { selected = emptySet(); selectionMode = false }) { Text("إلغاء") }
                    }
                }
            }
        }
    }
}

@Composable
private fun LottiePreview(uri: Uri) {
    val context = LocalContext.current
    val composition by produceState<com.airbnb.lottie.LottieComposition?>(initialValue = null, uri) {
        value = null
        val input = context.contentResolver.openInputStream(uri)
        if (input != null) {
            val task = LottieCompositionFactory.fromJsonInputStream(input, uri.toString())
            task.addListener { value = it }
            task.addFailureListener { value = null }
        }
    }
    AndroidView(
        factory = { ctx -> LottieAnimationView(ctx).apply { repeatCount = -1 } },
        update = { view ->
            if (composition != null && view.composition !== composition) {
                view.setComposition(composition!!)
                view.playAnimation()
            }
        },
        modifier = Modifier.fillMaxWidth().height(260.dp)
    )
}

