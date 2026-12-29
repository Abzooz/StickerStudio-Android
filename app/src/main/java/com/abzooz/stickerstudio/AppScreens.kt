package com.abzooz.stickerstudio

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.airbnb.lottie.compose.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File

enum class ScreenType { HOME, TELEGRAM_DOWNLOAD, CONVERT_SCREEN, GALLERY, FOLDER_GRID, SINGLE_VIEWER, EDITOR, SETTINGS }
enum class BrowserMode { VIEW_FOLDER, PICK_DEST_COPY, PICK_DEST_MOVE, PICK_SETTING_FOLDER, PICK_CONVERT_FOLDER, PICK_EDITOR_SAVE_COPY }

data class LogEntry(val label: String, val success: Boolean)

data class ConvertProgressState(
    val activeName: String = "",
    val progress: Int = 0,
    val isRunning: Boolean = false,
    val okCount: Int = 0,
    val failCount: Int = 0,
    val logList: List<LogEntry> = emptyList()
)

object ConvertServiceManager {
    val state = MutableStateFlow(ConvertProgressState())
    var quality = 85
    var fps = 18
    var outputSize = 512

    fun startConverting(context: Context, sourceItems: List<StickerFileItem>, destFolder: String) {
        if (destFolder.isBlank() || sourceItems.isEmpty()) return
        CoroutineScope(Dispatchers.IO).launch {
            state.value = ConvertProgressState(activeName = "جاري التحويل...", isRunning = true)
            var ok = 0
            var fail = 0
            val logs = mutableListOf<LogEntry>()
            val total = sourceItems.size
            sourceItems.forEachIndexed { idx, item ->
                try {
                    state.value = state.value.copy(
                        activeName = item.name,
                        progress = (idx * 100) / total.coerceAtLeast(1)
                    )
                    JsonToWebpConverter.convertStickerItemToWebp(
                        context = context,
                        item = item,
                        destFolder = destFolder,
                        outputSize = outputSize,
                        quality = quality,
                        fps = fps
                    )
                    ok++
                    logs.add(LogEntry("${item.name} -> WebP", true))
                } catch (_: Exception) {
                    fail++
                    logs.add(LogEntry(item.name, false))
                }
                state.value = state.value.copy(okCount = ok, failCount = fail, logList = logs.toList())
            }
            state.value = state.value.copy(
                activeName = "اكتمل التحويل ✓",
                progress = 100,
                isRunning = false
            )
        }
    }
}

@Composable
fun AppNavigation(onFinishApp: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val navStack = remember { mutableStateListOf(ScreenType.HOME) }
    var currentFolder by remember { mutableStateOf("") }
    var isFavGrid by remember { mutableStateOf(false) }
    var viewerItems by remember { mutableStateOf<List<StickerFileItem>>(emptyList()) }
    var viewerStartIdx by remember { mutableIntStateOf(0) }
    var currentViewerTitle by remember { mutableStateOf("") }
    var editorItem by remember { mutableStateOf<StickerFileItem?>(null) }
    var editorJson by remember { mutableStateOf("") }
    var browserOpen by remember { mutableStateOf(false) }
    var browserMode by remember { mutableStateOf(BrowserMode.VIEW_FOLDER) }
    var pendingOpItems by remember { mutableStateOf<List<StickerFileItem>>(emptyList()) }
    var pendingSettingKey by remember { mutableStateOf("") }
    var pendingEdCopy by remember { mutableStateOf<Pair<String, String>?>(null) }
    var gridReload by remember { mutableIntStateOf(0) }
    var settingsReload by remember { mutableIntStateOf(0) }
    var exitDialog by remember { mutableStateOf(false) }
    var runningExitDialog by remember { mutableStateOf(false) }
    var toastMsg by remember { mutableStateOf<String?>(null) }
    var toastSeq by remember { mutableIntStateOf(0) }
    val toast: (String) -> Unit = { m -> toastMsg = m; toastSeq++ }
    LaunchedEffect(toastSeq) { if (toastMsg != null) { delay(2300); toastMsg = null } }

    val dlState by TelegramDownloadService.progressState.collectAsState()
    val incoming by MainActivity.incomingStickerTrigger.collectAsState()
    LaunchedEffect(incoming) {
        incoming?.let { (path, _) ->
            val f = File(path)
            if (f.exists()) {
                viewerItems = listOf(StickerFileItem(f.name, f.absolutePath, false, f.length(), f.lastModified()))
                viewerStartIdx = 0
                currentViewerTitle = f.name
                if (navStack.lastOrNull() != ScreenType.SINGLE_VIEWER) navStack.add(ScreenType.SINGLE_VIEWER)
            }
        }
    }

    val convertPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val dest = SettingsManager.getFolderPath(context, "folder_edit", "")
            .ifBlank { SettingsManager.getFolderPath(context, "folder_json", "") }
            .ifBlank { File(Environment.getExternalStorageDirectory(), "Download/StickerStudio").absolutePath }
        scope.launch {
            try { toast("تم التحويل وحفظ الملف: ${StickerConverter.convertPickedUriAndSave(context, uri, dest)}") }
            catch (e: Exception) { toast(e.message ?: "تعذر تحويل الملف") }
        }
    }


    var showConvertDialog by remember { mutableStateOf(false) }
    var webpQuality by remember { mutableIntStateOf(85) }
    var webpFps by remember { mutableIntStateOf(18) }
    var convertingLabel by remember { mutableStateOf<String?>(null) }
    var convertingProgress by remember { mutableFloatStateOf(0f) }

    val jsonToWebpPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val dest = SettingsManager.getFolderPath(context, "folder_edit", "")
            .ifBlank { File(Environment.getExternalStorageDirectory(), "Download/StickerStudio_WebP").absolutePath }
        scope.launch {
            var okCount = 0
            var failCount = 0
            var lastName = ""
            var lastKb = 0L
            for ((idx, uri) in uris.withIndex()) {
                convertingLabel = "جاري تحويل ${idx + 1} / ${uris.size}..."
                convertingProgress = 0f
                try {
                    val (savedName, byteSize) = JsonToWebpConverter.convertUriToWebpAndSave(
                        context = context,
                        uri = uri,
                        destFolder = dest,
                        outputSize = 512,
                        quality = webpQuality,
                        fps = webpFps,
                        onFrameProgress = { cur, tot ->
                            convertingProgress = cur.toFloat() / tot.coerceAtLeast(1)
                            convertingLabel = "ملف ${idx + 1}/${uris.size} · إطار $cur/$tot"
                        }
                    )
                    okCount++
                    lastName = savedName
                    lastKb = (byteSize + 1023) / 1024
                } catch (_: Exception) {
                    failCount++
                }
            }
            convertingLabel = null
            if (okCount == 1 && failCount == 0) {
                toast("تم حفظ $lastName ($lastKb KB)")
            } else if (okCount > 0) {
                toast("تم تحويل $okCount ملف إلى WebP" + if (failCount > 0) " · فشل $failCount" else "")
            } else {
                toast("تعذر تحويل الملفات المختارة إلى WebP")
            }
        }
    }

    val screen = navStack.last()
    val handleBack: () -> Unit = {
        when {
            exitDialog -> exitDialog = false
            runningExitDialog -> runningExitDialog = false
            browserOpen -> browserOpen = false

            // تحذير التحميل من تيليجرام
            screen == ScreenType.TELEGRAM_DOWNLOAD && (dlState.isRunning || dlState.queue.any { it.status == QueueItemStatus.WAITING }) -> runningExitDialog = true

            // تحذير عملية تحويل الملصقات الجديدة
            screen == ScreenType.CONVERT_SCREEN && ConvertServiceManager.state.value.isRunning -> runningExitDialog = true

            navStack.size > 1 -> navStack.removeAt(navStack.size - 1)
            else -> exitDialog = true
        }
    }
    BackHandler(true) { handleBack() }

    val appColors = darkColorScheme(
        primary = Color(0xFF00D4B4),
        onPrimary = Color.White,
        secondary = PurpleRingColor,
        background = Color(0xFF0E121A),
        surface = Color(0xFF141822),
        onSurface = Color.White,
        onBackground = Color.White,
        onSurfaceVariant = Color(0xFFB8C2CC),
        outline = Color(0x6600D4B4)
    )

    MaterialTheme(colorScheme = appColors) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            SmokeBackground {
                Box(Modifier.fillMaxSize()) {
                    when (screen) {
                        ScreenType.HOME -> HomeScreen(
                            onDownload = { navStack.add(ScreenType.TELEGRAM_DOWNLOAD) },
                            onConvert = { navStack.add(ScreenType.CONVERT_SCREEN) },
                            onGallery = { navStack.add(ScreenType.GALLERY) }
                        )
                        ScreenType.TELEGRAM_DOWNLOAD -> TelegramDownloadScreen(toast)
                        ScreenType.CONVERT_SCREEN -> ConvertScreen(
                            onToast = toast,
                            onRequestFolderPicker = { mode -> browserMode = mode; browserOpen = true }
                        )
                        ScreenType.GALLERY -> GalleryScreen(
                            onOpenFolder = { browserMode = BrowserMode.VIEW_FOLDER; browserOpen = true },
                            onOpenFav = { isFavGrid = true; currentFolder = "الملصقات المفضلة"; navStack.add(ScreenType.FOLDER_GRID) }
                        )
                        ScreenType.FOLDER_GRID -> FolderGridScreen(
                            folderPath = currentFolder,
                            isFavoritesMode = isFavGrid,
                            reloadTick = gridReload,
                            onToast = toast,
                            onOpenSticker = { items, idx ->
                                viewerItems = items; viewerStartIdx = idx
                                currentViewerTitle = items.getOrNull(idx)?.name ?: ""
                                navStack.add(ScreenType.SINGLE_VIEWER)
                            },
                            onRequestFolderPicker = { mode, items ->
                                browserMode = mode; pendingOpItems = items; browserOpen = true
                            }
                        )
                        ScreenType.SINGLE_VIEWER -> SingleViewerScreen(
                            items = viewerItems,
                            startIndex = viewerStartIdx,
                            onToast = toast,
                            onTitleChanged = { nm -> currentViewerTitle = nm },
                            onItemsChanged = { upd ->
                                viewerItems = upd; gridReload++
                                if (upd.isEmpty() && navStack.size > 1) navStack.removeAt(navStack.size - 1)
                            },
                            onRequestFolderPicker = { mode, items ->
                                browserMode = mode; pendingOpItems = items; browserOpen = true
                            },
                            onOpenEditor = { it, json ->
                                editorItem = it; editorJson = json; navStack.add(ScreenType.EDITOR)
                            }
                        )
                        ScreenType.EDITOR -> editorItem?.let { ei ->
                            EditorScreen(ei, editorJson, toast) { fn, content ->
                                pendingEdCopy = fn to content
                                browserMode = BrowserMode.PICK_EDITOR_SAVE_COPY
                                browserOpen = true
                            }
                        }
                        ScreenType.SETTINGS -> SettingsScreen(settingsReload, toast) { k ->
                            pendingSettingKey = k; browserMode = BrowserMode.PICK_SETTING_FOLDER; browserOpen = true
                        }
                    }

                    val title = when (screen) {
                        ScreenType.TELEGRAM_DOWNLOAD -> "تحميل ملصقات تيليجرام"
                        ScreenType.CONVERT_SCREEN -> "تحويل الملصقات"
                        ScreenType.GALLERY -> "معرض الملصقات"
                        ScreenType.FOLDER_GRID -> if (isFavGrid) "الملصقات المفضلة" else SettingsManager.getFolderDisplayName(currentFolder)
                        ScreenType.SINGLE_VIEWER -> currentViewerTitle.ifBlank { "عرض الملصق" }
                        ScreenType.EDITOR -> editorItem?.name ?: "المحرر"
                        ScreenType.SETTINGS -> "الإعدادات"
                        ScreenType.HOME -> ""
                    }
                    if (title.isNotEmpty()) {
                        Text(
                            text = title,
                            color = Color.White,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 15.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.align(Alignment.TopCenter).padding(top = 26.dp, start = 74.dp, end = 74.dp)
                        )
                    }

                    if (screen != ScreenType.SETTINGS) {
                        IconButton(
                            onClick = { browserOpen = false; navStack.add(ScreenType.SETTINGS) },
                            modifier = Modifier.align(AbsoluteAlignment.TopRight).padding(top = 14.dp, end = 14.dp).size(48.dp).clip(CircleShape).background(BlobGradient)
                        ) { Icon(Icons.Default.Settings, "الإعدادات", tint = Color.White) }
                    }

                    IconButton(
                        onClick = handleBack,
                        modifier = Modifier.align(AbsoluteAlignment.TopLeft).padding(top = 14.dp, start = 14.dp).size(48.dp).clip(CircleShape).background(BlobGradient)
                    ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "رجوع", tint = Color.White) }

                    if (browserOpen) {
                        InternalFileBrowserOverlay(browserMode, { browserOpen = false }, toast) { chosen, isUri ->
                            browserOpen = false
                            when (browserMode) {
                                BrowserMode.VIEW_FOLDER -> {
                                    SettingsManager.addViewedFolder(context, ViewedFolderEntry(SettingsManager.getFolderDisplayName(chosen), chosen, isUri))
                                    isFavGrid = false; currentFolder = chosen
                                    if (navStack.lastOrNull() != ScreenType.FOLDER_GRID) navStack.add(ScreenType.FOLDER_GRID) else gridReload++
                                }
                                BrowserMode.PICK_DEST_COPY -> scope.launch {
                                    val n = FileOperations.copyFilesFast(context, pendingOpItems, chosen)
                                    val dn = SettingsManager.getFolderDisplayName(chosen)
                                    toast(if (n == 1) "تم نسخ الملف إلى $dn" else "تم نسخ $n ملفات إلى $dn")
                                }
                                BrowserMode.PICK_DEST_MOVE -> scope.launch {
                                    val n = FileOperations.moveFilesFast(context, pendingOpItems, chosen)
                                    val dn = SettingsManager.getFolderDisplayName(chosen)
                                    if (n > 0) {
                                        gridReload++
                                        if (screen == ScreenType.SINGLE_VIEWER) {
                                            val moved = pendingOpItems.map { it.path }.toSet()
                                            val rem = viewerItems.filterNot { moved.contains(it.path) }
                                            viewerItems = rem
                                            if (rem.isEmpty() && navStack.size > 1) navStack.removeAt(navStack.size - 1)
                                        }
                                        toast(if (n == 1) "تم نقل الملف إلى $dn" else "تم نقل $n ملفات إلى $dn")
                                    } else toast("تعذر نقل الملفات")
                                }
                                BrowserMode.PICK_SETTING_FOLDER -> {
                                    SettingsManager.setFolderPath(context, pendingSettingKey, chosen)
                                    settingsReload++
                                    toast("تم حفظ المجلد: ${SettingsManager.getFolderDisplayName(chosen)}")
                                }
                                BrowserMode.PICK_CONVERT_FOLDER -> {
                                    SettingsManager.setFolderPath(context, "folder_convert", chosen)
                                    toast("تم تحديد مجلد حفظ التحويل: ${SettingsManager.getFolderDisplayName(chosen)}")
                                }
                                BrowserMode.PICK_EDITOR_SAVE_COPY -> {
                                    pendingEdCopy?.let { (fn, ct) ->
                                        scope.launch {
                                            val nm = FileOperations.saveTextAsCopy(context, chosen, fn, ct)
                                            toast(if (nm != null) "تم حفظ النسخة: $nm" else "تعذر الحفظ")
                                        }
                                    }
                                    pendingEdCopy = null
                                }
                            }
                        }
                    }

                    if (showConvertDialog) {
                        AlertDialog(
                            onDismissRequest = { showConvertDialog = false },
                            title = { Text("تحويل الملصقات", fontWeight = FontWeight.Bold) },
                            text = {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Button(
                                        onClick = {
                                            showConvertDialog = false
                                            jsonToWebpPicker.launch(arrayOf("application/json", "text/plain", "application/octet-stream", "*/*"))
                                        },
                                        modifier = Modifier.fillMaxWidth().height(46.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00C4A7)),
                                        shape = RoundedCornerShape(12.dp)
                                    ) { Text("تحويل JSON → WebP (512×512)", fontWeight = FontWeight.Bold) }

                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text("الجودة:", fontSize = 12.sp, color = Color.LightGray)
                                        listOf(70, 85, 95).forEach { q ->
                                            FilterChip(webpQuality == q, { webpQuality = q }, { Text("$q%", fontSize = 11.sp) })
                                        }
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text("الإطارات:", fontSize = 12.sp, color = Color.LightGray)
                                        listOf(15, 18, 24).forEach { f ->
                                            FilterChip(webpFps == f, { webpFps = f }, { Text("$f fps", fontSize = 11.sp) })
                                        }
                                    }

                                    HorizontalDivider(color = Color(0x26FFFFFF))

                                    OutlinedButton(
                                        onClick = {
                                            showConvertDialog = false
                                            toast("اختر ملف TGS أو صورة لتحويله إلى JSON")
                                            convertPicker.launch(arrayOf("*/*"))
                                        },
                                        modifier = Modifier.fillMaxWidth().height(42.dp),
                                        shape = RoundedCornerShape(12.dp)
                                    ) { Text("تحويل TGS / صور → JSON", color = Color.White, fontSize = 13.sp) }
                                }
                            },
                            confirmButton = {},
                            dismissButton = { OutlinedButton({ showConvertDialog = false }) { Text("إغلاق") } },
                            containerColor = Color(0xFF161A22)
                        )
                    }

                    convertingLabel?.let { lbl ->
                        Dialog(onDismissRequest = {}) {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = Color(0xF512161E)),
                                shape = RoundedCornerShape(18.dp),
                                border = BorderStroke(1.5.dp, Color(0xFF00D4B4))
                            ) {
                                Column(
                                    Modifier.padding(20.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Text(lbl, color = Color.White, fontWeight = FontWeight.Bold)
                                    LinearProgressIndicator(
                                        progress = { convertingProgress },
                                        modifier = Modifier.fillMaxWidth().height(10.dp).clip(CircleShape),
                                        color = Color(0xFF00E5C3),
                                        trackColor = Color(0x44FFFFFF)
                                    )
                                }
                            }
                        }
                    }

                    if (exitDialog) Dialog({ exitDialog = false }) {
                        Card(
                            Modifier.fillMaxWidth(0.92f),
                            shape = RoundedCornerShape(22.dp),
                            colors = CardDefaults.cardColors(containerColor = Color(0xF512161E)),
                            border = BorderStroke(1.5.dp, Color(0xFF00D4B4))
                        ) {
                            Column(
                                Modifier.fillMaxWidth().padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(24.dp)
                            ) {
                                Text("هل تريد الخروج من التطبيق؟", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center)
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Button({ exitDialog = false; onFinishApp() }, Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(12.dp), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00C4A7))) {
                                        Text("✓ نعم", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                    }
                                    Spacer(Modifier.width(16.dp))
                                    OutlinedButton({ exitDialog = false }, Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(12.dp), border = BorderStroke(1.2.dp, Color(0x66FFFFFF))) {
                                        Text("✕ لا", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                    }
                                }
                            }
                        }
                    }

                    if (runningExitDialog) Dialog({ runningExitDialog = false }) {
                        Card(
                            Modifier.fillMaxWidth(0.92f),
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(containerColor = Color(0xF512161E)),
                            border = BorderStroke(1.5.dp, Color(0xFF00D4B4))
                        ) {
                            Column(Modifier.padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
                                Text("عملية جارية في الخلفية", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                                Text("هناك عمليات قيد التنفيذ، هل تريد متابعتها في الخلفية أم إيقافها؟", color = Color(0xFFD7DDF2), fontSize = 13.5.sp, textAlign = TextAlign.Center)
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Button({ runningExitDialog = false; navStack.removeAt(navStack.size - 1) }, Modifier.weight(1f).height(46.dp), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00C4A7))) {
                                        Text("متابعة بالخلفية", fontSize = 12.sp)
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Button({ TelegramDownloadService.cancelAll(); runningExitDialog = false; navStack.removeAt(navStack.size - 1) }, Modifier.weight(1f).height(46.dp), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444))) {
                                        Text("إيقاف الكل", fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }

                    AnimatedVisibility(
                        visible = toastMsg != null,
                        enter = fadeIn() + slideInVertically { it },
                        exit = fadeOut() + slideOutVertically { it },
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 26.dp, start = 16.dp, end = 16.dp)
                    ) {
                        Card(
                            shape = RoundedCornerShape(999.dp),
                            colors = CardDefaults.cardColors(containerColor = Color(0xF010161E)),
                            border = BorderStroke(1.2.dp, Color(0xFF00D4B4))
                        ) {
                            Text(toastMsg ?: "", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.5.sp, modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun HomeScreen(onDownload: () -> Unit, onConvert: () -> Unit, onGallery: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp),
            modifier = Modifier.widthIn(max = 420.dp).padding(16.dp)
        ) {
            Box(Modifier.fillMaxWidth(0.88f).height(88.dp).clip(Blob2Shape).background(BlobGradient).clickable { onDownload() }, contentAlignment = Alignment.Center) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Default.Download, null, tint = Color.White, modifier = Modifier.size(24.dp))
                    Text("تحميل ملصقات", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.weight(1f).height(76.dp).clip(Blob2Shape).background(BlobGradient).clickable { onConvert() }, contentAlignment = Alignment.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Icon(Icons.Default.Autorenew, null, tint = Color.White, modifier = Modifier.size(19.dp))
                        Text("تحويل الملصقات", fontSize = 15.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }
                Box(Modifier.weight(1f).height(76.dp).clip(Blob2Shape).background(BlobGradient).clickable { onGallery() }, contentAlignment = Alignment.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Icon(Icons.Default.PhotoLibrary, null, tint = Color.White, modifier = Modifier.size(19.dp))
                        Text("معرض الملصقات", fontSize = 15.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
fun GalleryScreen(onOpenFolder: () -> Unit, onOpenFav: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(22.dp),
            modifier = Modifier.widthIn(max = 310.dp).padding(16.dp)
        ) {
            Box(Modifier.fillMaxWidth().height(84.dp).clip(Blob2Shape).background(BlobGradient).clickable { onOpenFolder() }, contentAlignment = Alignment.Center) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.FolderOpen, null, tint = Color.White, modifier = Modifier.size(22.dp))
                    Text("فتح مجلد", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                }
            }
            Box(Modifier.fillMaxWidth().height(84.dp).clip(Blob2Shape).background(BlobGradient).clickable { onOpenFav() }, contentAlignment = Alignment.Center) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Star, null, tint = Color.White, modifier = Modifier.size(22.dp))
                    Text("الملصقات المفضلة", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                }
            }
        }
    }
}

@Composable
fun TelegramDownloadScreen(onToast: (String) -> Unit) {
    val context = LocalContext.current
    var link by remember { mutableStateOf("") }
    var saveJson by remember { mutableStateOf(true) }
    var saveOrig by remember { mutableStateOf(false) }
    var modeMenu by remember { mutableStateOf(false) }
    var qExpanded by remember { mutableStateOf(false) }
    var dupAsk by remember { mutableStateOf<Pair<String, String>?>(null) }
    val st by TelegramDownloadService.progressState.collectAsState()

    val downloadLogListState = rememberLazyListState()
    val convertLogListState = rememberLazyListState()

    LaunchedEffect(st.dlLog.size) {
        if (st.dlLog.isNotEmpty()) downloadLogListState.animateScrollToItem(0)
    }
    LaunchedEffect(st.cvLog.size) {
        if (st.cvLog.isNotEmpty()) convertLogListState.animateScrollToItem(0)
    }

    fun parsePack(raw: String): String? {
        val c = raw.trim(); if (c.isBlank()) return null
        return try {
            val u = Uri.parse(if (c.contains("://")) c else "https://$c")
            val h = u.host?.lowercase()?.removePrefix("www.") ?: ""
            if (h != "t.me" && h != "telegram.me") return null
            val ps = u.pathSegments.filter { it.isNotBlank() }
            if (ps.size != 2 || (ps[0].lowercase() != "addstickers" && ps[0].lowercase() != "addemoji")) return null
            if (ps[1].matches(Regex("[A-Za-z0-9_]{1,64}"))) ps[1] else null
        } catch (_: Exception) { null }
    }

    fun enqueue(l: String, p: String) {
        if (SettingsManager.getToken(context).isBlank()) { onToast("أضف رمز التوكن أولاً من الإعدادات"); return }
        if (saveJson && SettingsManager.getFolderPath(context, "folder_json", "").isBlank()) { onToast("اختر مجلد حفظ JSON من الإعدادات"); return }
        if (saveOrig && SettingsManager.getFolderPath(context, "folder_orig", "").isBlank()) { onToast("اختر مجلد حفظ الحزم الأصلية من الإعدادات"); return }
        if (TelegramDownloadService.enqueuePack(context, l, p, saveJson, saveOrig)) link = "" else onToast("قائمة الانتظار ممتلئة (10)")
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(top = 74.dp, start = 12.dp, end = 12.dp, bottom = 14.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Card(colors = CardDefaults.cardColors(containerColor = CardGlassBackground), shape = RoundedCornerShape(15.dp)) {
            Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box {
                    IconButton({ modeMenu = !modeMenu }, Modifier.size(44.dp).clip(CircleShape).background(TealGradient)) {
                        Icon(Icons.Default.Tune, null, tint = Color.White)
                    }
                    DropdownMenu(modeMenu, { modeMenu = false }, Modifier.background(Color(0xFF141820))) {
                        DropdownMenuItem(
                            text = { Text("JSON (تحويل إلى JSON)", color = Color.White) },
                            trailingIcon = { if (saveJson) Icon(Icons.Default.Check, null, tint = SuccessGreen) },
                            onClick = { if (!saveJson || saveOrig) saveJson = !saveJson else onToast("اختر صيغة واحدة على الأقل") }
                        )
                        DropdownMenuItem(
                            text = { Text("الأصل (حفظ الحزمة الأصلية)", color = Color.White) },
                            trailingIcon = { if (saveOrig) Icon(Icons.Default.Check, null, tint = SuccessGreen) },
                            onClick = { if (!saveOrig || saveJson) saveOrig = !saveOrig else onToast("اختر صيغة واحدة على الأقل") }
                        )
                    }
                }
                OutlinedTextField(link, { link = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("الصق رابط حزمة تيليجرام", fontSize = 12.5.sp) }, shape = RoundedCornerShape(11.dp))
                IconButton(
                    onClick = {
                        val p = parsePack(link) ?: run { onToast("أدخل رابط حزمة تيليجرام صحيحاً"); return@IconButton }
                        if (PackHistoryManager.hasPack(context, p, saveJson, saveOrig)) dupAsk = link.trim() to p
                        else enqueue(link.trim(), p)
                    },
                    modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(TealGradient)
                ) { Icon(Icons.Default.Download, null, tint = Color.White) }
            }
        }

        Card(Modifier.fillMaxWidth().height(42.dp), colors = CardDefaults.cardColors(containerColor = CardGlassBackground), shape = RoundedCornerShape(15.dp)) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(st.activePackName.ifBlank { "—" }, color = Color(0xFF5EEAD4), fontWeight = FontWeight.Bold)
            }
        }

        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = CardGlassBackground), shape = RoundedCornerShape(15.dp)) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BoxWithConstraints(Modifier.weight(1f).height(26.dp), contentAlignment = Alignment.CenterStart) {
                    LinearProgressIndicator(
                        progress = { st.progress / 100f },
                        modifier = Modifier.fillMaxWidth().height(15.dp).clip(CircleShape),
                        color = Color(0xFF00E5C3),
                        trackColor = Color(0x88080C12)
                    )
                    Text("🏃🏻", fontSize = 19.sp, modifier = Modifier.offset(x = (maxWidth - 24.dp) * (st.progress / 100f)))
                }
                Box(Modifier.size(54.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawCircle(Color(0xFF1B2B3E), style = Stroke(5.dp.toPx()))
                        drawArc(PurpleRingColor, -90f, (st.progress / 100f) * 360f, false, style = Stroke(5.5.dp.toPx(), cap = StrokeCap.Round))
                    }
                    Text("${st.progress}%", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
                }
            }
        }

        Row(Modifier.fillMaxWidth().height(235.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(Triple("سجل التحميل", st.dlLog, st.dlOk to st.dlFail), Triple("سجل التحويل", st.cvLog, st.cvOk to st.cvFail)).forEach { (title, list, counts) ->
                Card(Modifier.weight(1f).fillMaxHeight(), colors = CardDefaults.cardColors(containerColor = CardGlassBackground), shape = RoundedCornerShape(15.dp)) {
                    Column(Modifier.padding(8.dp)) {
                        Text(title, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = Color.White, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                        HorizontalDivider(color = Color(0x1FFFFFFF), modifier = Modifier.padding(vertical = 4.dp))
                        val logListState = if (title == "سجل التحميل") downloadLogListState else convertLogListState
                        LazyColumn(state = logListState, modifier = Modifier.weight(1f)) {
                            items(list.reversed()) { e ->
                                Text("${if (e.success) "✓" else "✕"} ${e.label}", fontSize = 11.sp, color = if (e.success) SuccessGreen else ErrorPink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        HorizontalDivider(color = Color(0x1FFFFFFF), modifier = Modifier.padding(vertical = 4.dp))
                        Text("نجح ${counts.first} · فشل ${counts.second}", fontSize = 11.sp, color = Color.LightGray, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }

        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = CardGlassBackground), shape = RoundedCornerShape(15.dp)) {
            Column(Modifier.padding(8.dp)) {
                val wait = st.queue.count { it.status == QueueItemStatus.WAITING }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0x88080C12))
                        .clickable { qExpanded = !qExpanded }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("قائمة الانتظار", color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Text("$wait/10", color = Color(0xFF9FF7E8), fontWeight = FontWeight.Bold)
                    Icon(if (qExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null, tint = Color.White)
                }
                if (qExpanded) {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 122.dp).padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        items(st.queue, key = { it.id }) { q ->
                            Row(
                                Modifier.fillMaxWidth().height(36.dp).clip(RoundedCornerShape(9.dp)).background(Color(0xAA080C12)).padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                when (q.status) {
                                    QueueItemStatus.DONE -> Icon(Icons.Default.Check, null, tint = SuccessGreen, modifier = Modifier.size(16.dp))
                                    QueueItemStatus.FAILED -> Icon(Icons.Default.Close, null, tint = ErrorPink, modifier = Modifier.size(16.dp))
                                    QueueItemStatus.RUNNING -> CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = Color(0xFF00E5C3))
                                    QueueItemStatus.WAITING -> Icon(Icons.Default.HourglassEmpty, null, tint = GoldStarColor, modifier = Modifier.size(16.dp))
                                }
                                Text(q.packName, color = Color.White, fontSize = 12.5.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (q.status != QueueItemStatus.RUNNING) {
                                    IconButton({ TelegramDownloadService.removeWaitingItem(q.id) }, Modifier.size(24.dp)) {
                                        Icon(Icons.Default.Close, null, tint = ErrorPink, modifier = Modifier.size(15.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    dupAsk?.let { (l, p) ->
        AlertDialog(
            onDismissRequest = { dupAsk = null },
            title = { Text("تأكيد التكرار", fontWeight = FontWeight.Bold) },
            text = { Text("لقد حملت/حولت الحزمة [$p] من قبل، هل تريد تكرار ذلك مرة أخرى؟") },
            confirmButton = { Button({ dupAsk = null; enqueue(l, p) }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00C4A7))) { Text("نعم، كرر") } },
            dismissButton = { OutlinedButton({ dupAsk = null }) { Text("إلغاء") } },
            containerColor = Color(0xFF161A22)
        )
    }
}

@Composable
fun InternalFileBrowserOverlay(
    mode: BrowserMode,
    onDismiss: () -> Unit,
    onToast: (String) -> Unit,
    onFolderChosen: (String, Boolean) -> Unit
) {
    val context = LocalContext.current
    val root = remember { Environment.getExternalStorageDirectory() }
    var cur by remember { mutableStateOf(root) }
    var entries by remember { mutableStateOf<List<File>>(emptyList()) }
    var newFolderDlg by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var drawerOpen by remember { mutableStateOf(false) }
    var viewedList by remember { mutableStateOf(SettingsManager.getViewedFolders(context)) }
    val safPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: Exception) {}
            onFolderChosen(uri.toString(), true)
        }
    }

    LaunchedEffect(cur) {
        entries = (cur.listFiles() ?: emptyArray()).sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
    }
    LaunchedEffect(mode) {
        if (mode == BrowserMode.VIEW_FOLDER && viewedList.isNotEmpty()) drawerOpen = true
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x99040508))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onDismiss() },
        contentAlignment = Alignment.Center
    ) {
        Card(
            Modifier
                .widthIn(max = 390.dp)
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.80f)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
            colors = CardDefaults.cardColors(containerColor = Color(0xF510141C)),
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.5.dp, Color(0xFF00D4B4))
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    FilterChip(cur.absolutePath == root.absolutePath, { cur = root }, { Text("📱 ذاكرة الهاتف", fontSize = 11.sp) })
                    FilterChip(cur.name == "Download", { File(root, "Download").takeIf { it.exists() }?.let { cur = it } }, { Text("⬇ Download", fontSize = 11.sp) })
                    FilterChip(false, { safPicker.launch(null) }, { Text("📂 متصفح النظام", fontSize = 11.sp, color = GoldStarColor) })
                    if (mode == BrowserMode.VIEW_FOLDER) {
                        FilterChip(drawerOpen, { viewedList = SettingsManager.getViewedFolders(context); drawerOpen = !drawerOpen }, { Text("📁 العرض (${viewedList.size})", fontSize = 11.sp) })
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.clip(RoundedCornerShape(11.dp)).background(Color(0xAA080C12)).padding(horizontal = 4.dp)
                ) {
                    IconButton({ if (cur.absolutePath != root.absolutePath) cur.parentFile?.let { cur = it } }, enabled = cur.absolutePath != root.absolutePath, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.ArrowUpward, null, tint = Color.White)
                    }
                    Text(cur.absolutePath, color = Color(0xFF9FF7E8), fontSize = 11.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    IconButton({ newName = ""; newFolderDlg = true }, Modifier.size(34.dp)) {
                        Icon(Icons.Default.CreateNewFolder, null, tint = Color.White)
                    }
                }

                if (drawerOpen && mode == BrowserMode.VIEW_FOLDER) {
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF17202B)), shape = RoundedCornerShape(12.dp)) {
                        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 180.dp).padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            items(viewedList) { vf ->
                                Row(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(Color(0x2200D4B4)).clickable { onFolderChosen(vf.path, vf.isUri) }.padding(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.History, null, tint = Color(0xFF5EEAD4), modifier = Modifier.size(18.dp))
                                    Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                                        Text(vf.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                        Text(vf.path, color = Color.LightGray, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    IconButton({ SettingsManager.removeViewedFolder(context, vf.path); viewedList = SettingsManager.getViewedFolders(context) }, Modifier.size(26.dp)) {
                                        Icon(Icons.Default.Close, null, tint = ErrorPink, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                }

                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(entries.filter { it.isDirectory || it.name.endsWith(".json", true) }) { f ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(11.dp)).background(Color(0x880E121A)).clickable { if (f.isDirectory) cur = f }.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(if (f.isDirectory) Icons.Default.Folder else Icons.Default.Description, null, tint = if (f.isDirectory) GoldStarColor else Color(0xFF5EEAD4))
                            Text(f.name, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            if (f.isDirectory) Icon(Icons.Default.ChevronLeft, null, tint = Color.Gray)
                        }
                    }
                }

                Button(
                    onClick = { onFolderChosen(cur.absolutePath, false) },
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00C4A7)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(
                        when (mode) {
                            BrowserMode.VIEW_FOLDER -> "فتح هذا المجلد للعرض"
                            BrowserMode.PICK_DEST_COPY -> "نسخ إلى هذا المجلد"
                            BrowserMode.PICK_DEST_MOVE -> "نقل إلى هذا المجلد"
                            else -> "اختيار هذا المجلد"
                        },
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }

    if (newFolderDlg) {
        AlertDialog(
            onDismissRequest = { newFolderDlg = false },
            title = { Text("إنشاء مجلد جديد") },
            text = { OutlinedTextField(newName, { newName = it }, singleLine = true, placeholder = { Text("اسم المجلد") }) },
            confirmButton = {
                Button({
                    val n = newName.trim()
                    if (n.isNotEmpty() && File(cur, n).mkdirs()) { cur = File(cur, n); onToast("تم إنشاء المجلد") }
                    newFolderDlg = false
                }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00C4A7))) { Text("إنشاء") }
            },
            dismissButton = { OutlinedButton({ newFolderDlg = false }) { Text("إلغاء") } },
            containerColor = Color(0xFF161A22)
        )
    }
}

@Composable
fun FolderGridScreen(
    folderPath: String,
    isFavoritesMode: Boolean,
    reloadTick: Int,
    onToast: (String) -> Unit,
    onOpenSticker: (List<StickerFileItem>, Int) -> Unit,
    onRequestFolderPicker: (BrowserMode, List<StickerFileItem>) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var rawItems by remember { mutableStateOf<List<StickerFileItem>>(emptyList()) }
    var sortMode by remember { mutableStateOf(SettingsManager.getSortMode(context)) }
    var viewMode by remember { mutableStateOf(SettingsManager.getViewMode(context)) }
    var cols by remember { mutableIntStateOf(SettingsManager.getGridCols(context)) }
    var rows by remember { mutableIntStateOf(SettingsManager.getGridRows(context)) }
    var listCount by remember { mutableIntStateOf(SettingsManager.getListCount(context)) }
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var sortMenuOpen by remember { mutableStateOf(false) }
    var dimsDlg by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var delConfirm by remember { mutableStateOf(false) }
    var favNames by remember { mutableStateOf(FavoritesManager.getFavoriteStickerNames(context)) }
    var folderFav by remember { mutableStateOf(FavoritesManager.isFolderFavorite(context, folderPath)) }

    LaunchedEffect(folderPath, isFavoritesMode, reloadTick) {
        rawItems = if (isFavoritesMode) FavoritesManager.getFavoriteStickers(context) else FileOperations.listJsonFiles(context, folderPath)
        favNames = FavoritesManager.getFavoriteStickerNames(context)
        folderFav = FavoritesManager.isFolderFavorite(context, folderPath)
    }

    val filtered = remember(rawItems, searchQuery, sortMode) {
        val q = searchQuery.trim().lowercase()
        rawItems.filter { q.isEmpty() || it.name.lowercase().contains(q) }.sortedWith { a, b ->
            when (sortMode) {
                "name-desc" -> b.name.compareTo(a.name, true)
                "size-asc" -> a.size.compareTo(b.size)
                "size-desc" -> b.size.compareTo(a.size)
                "date-desc" -> b.modified.compareTo(a.modified)
                "date-asc" -> a.modified.compareTo(b.modified)
                else -> a.name.compareTo(b.name, true)
            }
        }
    }

    fun closeOverlays() { sortMenuOpen = false; if (searchOpen) { searchOpen = false; searchQuery = "" } }

    Column(Modifier.fillMaxSize().padding(top = 74.dp, start = 10.dp, end = 10.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        // شريط الأزرار العلوي المنظم بمسافات متساوية
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(DarkGlassBackground)
                .border(1.dp, Color(0x30FFE096), RoundedCornerShape(14.dp))
                .padding(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("${filtered.size} JSON", color = Color(0xFF9FF7E8), fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).padding(start = 6.dp))

            Box(
                Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(TealGradient).pointerInput(viewMode) {
                    awaitEachGesture {
                        awaitFirstDown()
                        var longFired = false
                        val holdJob = scope.launch {
                            delay(2000L)
                            longFired = true
                            closeOverlays()
                            dimsDlg = true
                        }
                        val up = waitForUpOrCancellation()
                        holdJob.cancel()
                        if (!longFired && up != null) {
                            closeOverlays()
                            viewMode = if (viewMode == "grid") "list" else "grid"
                            SettingsManager.setViewMode(context, viewMode)
                        }
                    }
                },
                contentAlignment = Alignment.Center
            ) { Icon(if (viewMode == "grid") Icons.Default.ViewList else Icons.Default.GridView, null, tint = Color.White, modifier = Modifier.size(18.dp)) }

            IconButton({ sortMenuOpen = false; searchOpen = !searchOpen; if (!searchOpen) searchQuery = "" }, Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(TealGradient)) {
                Icon(Icons.Default.Search, null, tint = Color.White, modifier = Modifier.size(18.dp))
            }

            IconButton(
                onClick = {
                    closeOverlays()
                    if (selected.isNotEmpty()) {
                        val items = filtered.filter { selected.contains(it.path) }
                        val added = FavoritesManager.addStickersToFavorites(context, items)
                        favNames = FavoritesManager.getFavoriteStickerNames(context); selected = emptySet()
                        onToast(if (added > 0) "تم اضافة العناصر للمفضلة" else "موجودة في المفضلة سابقاً")
                    } else if (!isFavoritesMode) {
                        folderFav = FavoritesManager.toggleFolderFavorite(context, folderPath)
                        onToast(if (folderFav) "تم اضافة المجلد للمفضلة" else "تمت إزالة المجلد من المفضلة")
                    }
                },
                modifier = Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(TealGradient)
            ) { Icon(Icons.Default.Star, null, tint = if (selected.isEmpty() && folderFav) GoldStarColor else Color.White, modifier = Modifier.size(18.dp)) }

            Box {
                IconButton({ if (searchOpen) { searchOpen = false; searchQuery = "" }; sortMenuOpen = !sortMenuOpen }, Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(TealGradient)) {
                    Icon(Icons.Default.SwapVert, null, tint = Color.White, modifier = Modifier.size(18.dp))
                }
                DropdownMenu(sortMenuOpen, { sortMenuOpen = false }, Modifier.background(Color(0xFF141820))) {
                    listOf(
                        "name-asc" to "بالاسم تصاعدي", "name-desc" to "بالاسم تنازلي",
                        "size-asc" to "بالحجم تصاعدي", "size-desc" to "بالحجم تنازلي",
                        "date-desc" to "بالتاريخ الأحدث", "date-asc" to "بالتاريخ الأقدم"
                    ).forEach { (k, lbl) ->
                        DropdownMenuItem(
                            text = { Text(lbl, color = if (sortMode == k) Color(0xFF5EEAD4) else Color.White) },
                            trailingIcon = { if (sortMode == k) Icon(Icons.Default.Check, null, tint = SuccessGreen) },
                            onClick = { sortMode = k; SettingsManager.setSortMode(context, k); sortMenuOpen = false }
                        )
                    }
                }
            }
        }

        if (searchOpen) {
            OutlinedTextField(searchQuery, { searchQuery = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("ابحث عن ملصق...") }, shape = RoundedCornerShape(12.dp))
        }

        // شريط التحديد المتعدد المنظم بمسافات مريحة وغير متلاصقة
        AnimatedVisibility(selected.isNotEmpty()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xDD0C222A))
                    .border(1.dp, Color(0xFF00D4B4), RoundedCornerShape(14.dp))
                    .padding(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                IconButton({ selected = emptySet() }, Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(TealGradient)) { Icon(Icons.Default.Close, null, tint = Color.White, modifier = Modifier.size(16.dp)) }
                Text("${selected.size}/${filtered.size}", color = Color(0xFF9FF7E8), fontWeight = FontWeight.Bold, fontSize = 11.sp, modifier = Modifier.weight(1f).padding(horizontal = 2.dp))
                IconButton({ selected = if (filtered.all { selected.contains(it.path) }) emptySet() else filtered.map { it.path }.toSet() }, Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(TealGradient)) { Icon(Icons.Default.SelectAll, null, tint = Color.White, modifier = Modifier.size(16.dp)) }
                IconButton({ FileOperations.shareItems(context, filtered.filter { selected.contains(it.path) }) }, Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(TealGradient)) { Icon(Icons.Default.Share, null, tint = Color.White, modifier = Modifier.size(16.dp)) }
                IconButton({
                    val idxs = filtered.mapIndexedNotNull { i, it -> if (selected.contains(it.path)) i else null }
                    if (idxs.size >= 2) { selected = (idxs.min()..idxs.max()).map { filtered[it].path }.toSet() } else onToast("حدد ملصقين أولاً")
                }, Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(TealGradient)) { Icon(Icons.Default.SwapHoriz, null, tint = Color.White, modifier = Modifier.size(16.dp)) }
                IconButton({ onRequestFolderPicker(BrowserMode.PICK_DEST_MOVE, filtered.filter { selected.contains(it.path) }); selected = emptySet() }, Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(TealGradient)) { Icon(Icons.Default.DriveFileMove, null, tint = Color.White, modifier = Modifier.size(16.dp)) }
                IconButton({ onRequestFolderPicker(BrowserMode.PICK_DEST_COPY, filtered.filter { selected.contains(it.path) }); selected = emptySet() }, Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(TealGradient)) { Icon(Icons.Default.ContentCopy, null, tint = Color.White, modifier = Modifier.size(16.dp)) }
                IconButton({ delConfirm = true }, Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(TealGradient)) { Icon(Icons.Default.Delete, null, tint = Color.White, modifier = Modifier.size(16.dp)) }
            }
        }

        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val cellH = if (viewMode == "grid") ((maxHeight - 6.dp * (rows - 1)) / rows).coerceAtLeast(70.dp)
            else ((maxHeight - 6.dp * (listCount - 1)) / listCount).coerceAtLeast(52.dp)

            if (viewMode == "grid") {
                LazyVerticalGrid(GridCells.Fixed(cols), modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(filtered, key = { _, it -> it.path }) { idx, item ->
                        val isSel = selected.contains(item.path)
                        Card(
                            Modifier.height(cellH).pointerInput(item.path) {
                                detectTapGestures(
                                    onLongPress = { closeOverlays(); selected = selected + item.path },
                                    onTap = { closeOverlays(); if (selected.isNotEmpty()) selected = if (isSel) selected - item.path else selected + item.path else onOpenSticker(filtered, idx) }
                                )
                            },
                            border = if (isSel) BorderStroke(2.dp, Color(0xFF00E5C3)) else BorderStroke(1.dp, Color(0x28FFE096)),
                            colors = CardDefaults.cardColors(containerColor = CardGlassBackground)
                        ) {
                            Column(Modifier.fillMaxSize()) {
                                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    StickerThumbnail(item)
                                    if (isSel) Icon(Icons.Default.CheckCircle, null, tint = Color(0xFF00E5C3), modifier = Modifier.align(Alignment.TopStart).padding(3.dp).size(18.dp))
                                    if (favNames.contains(item.name)) Text("★", color = GoldStarColor, fontSize = 13.sp, modifier = Modifier.align(Alignment.TopEnd).padding(3.dp))
                                }
                                Text(item.name, color = Color.White, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp))
                            }
                        }
                    }
                }
            } else {
                LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(filtered, key = { _, it -> it.path }) { idx, item ->
                        val isSel = selected.contains(item.path)
                        Card(
                            Modifier.fillMaxWidth().height(cellH).pointerInput(item.path) {
                                detectTapGestures(
                                    onLongPress = { closeOverlays(); selected = selected + item.path },
                                    onTap = { closeOverlays(); if (selected.isNotEmpty()) selected = if (isSel) selected - item.path else selected + item.path else onOpenSticker(filtered, idx) }
                                )
                            },
                            border = if (isSel) BorderStroke(2.dp, Color(0xFF00E5C3)) else null,
                            colors = CardDefaults.cardColors(containerColor = CardGlassBackground)
                        ) {
                            Row(Modifier.fillMaxSize().padding(6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Box(Modifier.fillMaxHeight().aspectRatio(1f), contentAlignment = Alignment.Center) { StickerThumbnail(item) }
                                Text(item.name, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                if (favNames.contains(item.name)) Text("★", color = GoldStarColor, fontSize = 16.sp)
                            }
                        }
                    }
                }
            }
        }
    }

    if (dimsDlg) {
        var cTxt by remember { mutableStateOf(cols.toString()) }
        var rTxt by remember { mutableStateOf(rows.toString()) }
        var lTxt by remember { mutableStateOf(listCount.toString()) }
        AlertDialog(
            onDismissRequest = { dimsDlg = false },
            title = { Text(if (viewMode == "grid") "أبعاد الشبكة" else "عدد الملصقات المعروضة") },
            text = {
                if (viewMode == "grid") Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(cTxt, { cTxt = it }, Modifier.weight(1f), label = { Text("الأعمدة") }, singleLine = true)
                    OutlinedTextField(rTxt, { rTxt = it }, Modifier.weight(1f), label = { Text("الصفوف") }, singleLine = true)
                } else OutlinedTextField(lTxt, { lTxt = it }, label = { Text("العدد") }, singleLine = true)
            },
            confirmButton = {
                Button({
                    if (viewMode == "grid") {
                        cols = cTxt.toIntOrNull()?.coerceIn(1, 9) ?: cols
                        rows = rTxt.toIntOrNull()?.coerceIn(1, 9) ?: rows
                        SettingsManager.setGridCols(context, cols); SettingsManager.setGridRows(context, rows)
                    } else {
                        listCount = lTxt.toIntOrNull()?.coerceIn(1, 20) ?: listCount
                        SettingsManager.setListCount(context, listCount)
                    }
                    dimsDlg = false
                }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00C4A7))) { Text("تطبيق") }
            },
            dismissButton = { OutlinedButton({ dimsDlg = false }) { Text("إلغاء") } },
            containerColor = Color(0xFF161A22)
        )
    }

    if (delConfirm) {
        val toDel = filtered.filter { selected.contains(it.path) }
        AlertDialog(
            onDismissRequest = { delConfirm = false },
            title = { Text("تأكيد الحذف") },
            text = { Text(if (toDel.size == 1) "حذف هذا الملف نهائياً؟" else "حذف ${toDel.size} ملفات نهائياً؟") },
            confirmButton = {
                Button({
                    delConfirm = false
                    scope.launch {
                        val n = FileOperations.deleteFiles(context, toDel)
                        rawItems = rawItems.filterNot { d -> toDel.any { it.path == d.path } }
                        selected = emptySet()
                        onToast(if (n == 1) "تم حذف الملف" else "تم حذف $n ملفات")
                    }
                }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444))) { Text("نعم") }
            },
            dismissButton = { OutlinedButton({ delConfirm = false }) { Text("لا") } },
            containerColor = Color(0xFF161A22)
        )
    }
}

@Composable
private fun StickerThumbnail(item: StickerFileItem) {
    val context = LocalContext.current
    var jsonStr by remember(item.path) { mutableStateOf<String?>(null) }
    LaunchedEffect(item.path) { if (item.isUri) jsonStr = FileOperations.readText(context, item) }
    val comp by rememberLottieComposition(
        if (!item.isUri) LottieCompositionSpec.File(item.path)
        else LottieCompositionSpec.JsonString(jsonStr ?: "{}")
    )
    if (comp != null) LottieAnimation(comp, iterations = LottieConstants.IterateForever, modifier = Modifier.fillMaxSize(0.92f))
    else CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color(0xFF00D4B4))
}

@Composable
fun SingleViewerScreen(
    items: List<StickerFileItem>,
    startIndex: Int,
    onToast: (String) -> Unit,
    onTitleChanged: (String) -> Unit,
    onItemsChanged: (List<StickerFileItem>) -> Unit,
    onRequestFolderPicker: (BrowserMode, List<StickerFileItem>) -> Unit,
    onOpenEditor: (StickerFileItem, String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    if (items.isEmpty()) return
    val pager = rememberPagerState(initialPage = startIndex.coerceIn(0, items.lastIndex)) { items.size }
    val cur = items.getOrNull(pager.currentPage) ?: items.first()
    LaunchedEffect(cur.path) { onTitleChanged(cur.name) }
    var fav by remember(cur.path) { mutableStateOf(FavoritesManager.isStickerFavorite(context, cur.name)) }
    var delDlg by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().padding(top = 76.dp, start = 12.dp, end = 12.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Card(Modifier.weight(1f).fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0x700A0E14)), shape = RoundedCornerShape(20.dp), border = BorderStroke(1.dp, Color(0x33FFE096))) {
            Box(Modifier.fillMaxSize()) {
                HorizontalPager(pager, modifier = Modifier.fillMaxSize()) { page ->
                    val it = items[page]
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        var j by remember(it.path) { mutableStateOf<String?>(null) }
                        LaunchedEffect(it.path) { if (it.isUri) j = FileOperations.readText(context, it) }
                        val c by rememberLottieComposition(if (!it.isUri) LottieCompositionSpec.File(it.path) else LottieCompositionSpec.JsonString(j ?: "{}"))
                        LottieAnimation(c, iterations = LottieConstants.IterateForever, modifier = Modifier.fillMaxSize(0.88f))
                    }
                }
                if (fav) Text("★", color = GoldStarColor, fontSize = 24.sp, modifier = Modifier.align(Alignment.TopEnd).padding(14.dp))
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(DarkGlassBackground)
                .border(1.dp, Color(0x33FFE096), RoundedCornerShape(18.dp))
                .padding(8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            IconButton({ delDlg = true }, Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).background(TealGradient)) { Icon(Icons.Default.Delete, "حذف", tint = Color.White) }
            IconButton({ onRequestFolderPicker(BrowserMode.PICK_DEST_MOVE, listOf(cur)) }, Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).background(TealGradient)) { Icon(Icons.Default.DriveFileMove, "نقل", tint = Color.White) }
            IconButton({ onRequestFolderPicker(BrowserMode.PICK_DEST_COPY, listOf(cur)) }, Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).background(TealGradient)) { Icon(Icons.Default.ContentCopy, "نسخ", tint = Color.White) }
            IconButton({ FileOperations.shareItems(context, listOf(cur)) }, Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).background(TealGradient)) { Icon(Icons.Default.Share, "مشاركة", tint = Color.White) }
            IconButton({
                scope.launch {
                    val txt = FileOperations.readText(context, cur)
                    if (!txt.isNullOrBlank()) onOpenEditor(cur, txt) else onToast("تعذر فتح الملف للتحرير")
                }
            }, Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).background(TealGradient)) { Icon(Icons.Default.Edit, "تحرير", tint = Color.White) }
            IconButton({
                fav = FavoritesManager.toggleStickerFavorite(context, cur)
                onToast(if (fav) "تم اضافة الملصق للمفضلة" else "تمت إزالة الملصق من المفضلة")
            }, Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).background(TealGradient)) { Icon(Icons.Default.Star, "مفضلة", tint = if (fav) GoldStarColor else Color.White) }
        }
    }

    if (delDlg) {
        AlertDialog(
            onDismissRequest = { delDlg = false },
            title = { Text("تأكيد الحذف") },
            text = { Text("حذف هذا الملف نهائياً؟") },
            confirmButton = {
                Button({
                    delDlg = false
                    scope.launch {
                        val ok = FileOperations.deleteFiles(context, listOf(cur)) > 0
                        if (ok) { onToast("تم حذف الملف"); onItemsChanged(items.filterNot { it.path == cur.path }) }
                        else onToast("تعذر حذف الملف")
                    }
                }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444))) { Text("نعم") }
            },
            dismissButton = { OutlinedButton({ delDlg = false }) { Text("لا") } },
            containerColor = Color(0xFF161A22)
        )
    }
}

@Composable
fun SettingsScreen(reloadTick: Int, onToast: (String) -> Unit, onPickFolderRequest: (String) -> Unit) {
    val context = LocalContext.current
    var sort by remember(reloadTick) { mutableStateOf(SettingsManager.getSortMode(context)) }
    var token by remember(reloadTick) { mutableStateOf(SettingsManager.getToken(context)) }
    var origF by remember(reloadTick) { mutableStateOf(SettingsManager.getFolderDisplayName(SettingsManager.getFolderPath(context, "folder_orig", ""))) }
    var jsonF by remember(reloadTick) { mutableStateOf(SettingsManager.getFolderDisplayName(SettingsManager.getFolderPath(context, "folder_json", ""))) }
    var logsF by remember(reloadTick) { mutableStateOf(SettingsManager.getFolderDisplayName(SettingsManager.getFolderPath(context, "folder_logs", ""))) }
    var editF by remember(reloadTick) { mutableStateOf(SettingsManager.getFolderDisplayName(SettingsManager.getFolderPath(context, "folder_edit", ""))) }
    var showSort by remember { mutableStateOf(false) }
    var showToken by remember { mutableStateOf(false) }
    var tokenDraft by remember { mutableStateOf("") }
    val sortLabels = mapOf(
        "name-asc" to "بالاسم تصاعدي", "name-desc" to "بالاسم تنازلي",
        "size-asc" to "بالحجم تصاعدي", "size-desc" to "بالحجم تنازلي",
        "date-desc" to "بالتاريخ الأحدث", "date-asc" to "بالتاريخ الأقدم"
    )

    Column(
        Modifier.fillMaxSize().padding(top = 76.dp, start = 12.dp, end = 12.dp, bottom = 14.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SettingRowCard("طريقة الفرز", Icons.Default.Sort, sortLabels[sort] ?: "بالاسم تصاعدي", true) { showSort = true }
        SettingRowCard("رمز التوكن", Icons.Default.Key, if (token.isNotBlank()) "تم حفظ رمز التوكن ✓" else "غير مضاف", ok = token.isNotBlank()) { tokenDraft = token; showToken = true }
        SettingRowCard("مجلد حفظ الحزم الأصلية", Icons.Default.Inventory2, origF) { onPickFolderRequest("folder_orig") }
        SettingRowCard("مجلد حفظ حزم JSON", Icons.Default.AutoAwesome, jsonF) { onPickFolderRequest("folder_json") }
        SettingRowCard("مجلد حفظ السجلات", Icons.Default.Description, logsF) { onPickFolderRequest("folder_logs") }
        SettingRowCard("مجلد حفظ التحرير", Icons.Default.ColorLens, editF) { onPickFolderRequest("folder_edit") }
    }

    if (showSort) {
        AlertDialog(
            onDismissRequest = { showSort = false },
            title = { Text("طريقة الفرز") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    sortLabels.forEach { (k, lbl) ->
                        Card(
                            Modifier.fillMaxWidth().clickable { sort = k; SettingsManager.setSortMode(context, k); showSort = false; onToast("تم تغيير الفرز") },
                            colors = CardDefaults.cardColors(containerColor = if (sort == k) Color(0x3300D4B4) else Color(0x1AFFFFFF))
                        ) {
                            Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(lbl, color = Color.White)
                                if (sort == k) Icon(Icons.Default.Check, null, tint = SuccessGreen)
                            }
                        }
                    }
                }
            },
            confirmButton = { OutlinedButton({ showSort = false }) { Text("إغلاق") } },
            containerColor = Color(0xFF161A22)
        )
    }

    if (showToken) {
        AlertDialog(
            onDismissRequest = { showToken = false },
            title = { Text("رمز توكن تيليجرام") },
            text = { OutlinedTextField(tokenDraft, { tokenDraft = it }, singleLine = true, visualTransformation = PasswordVisualTransformation(), placeholder = { Text("123456:ABC-DEF...") }) },
            confirmButton = {
                Button({ token = tokenDraft.trim(); SettingsManager.setToken(context, token); showToken = false; onToast("تم حفظ رمز التوكن") }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00C4A7))) { Text("حفظ") }
            },
            dismissButton = { OutlinedButton({ showToken = false }) { Text("إلغاء") } },
            containerColor = Color(0xFF161A22)
        )
    }
}

@Composable
private fun SettingRowCard(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    value: String,
    hi: Boolean = false,
    ok: Boolean = false,
    onClick: () -> Unit
) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = CardGlassBackground), shape = RoundedCornerShape(14.dp)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(icon, null, tint = Color(0xFF5EEAD4))
            Column(Modifier.weight(1f)) {
                Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Text(value, color = when { ok -> SuccessGreen; hi -> Color(0xFF5EEAD4); else -> Color(0xFFB8C2CC) }, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Button(onClick, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00C4A7)), shape = RoundedCornerShape(10.dp)) {
                Text("تعديل", fontSize = 12.sp)
            }
        }
    }
}

@Composable
fun ConvertScreen(onToast: (String) -> Unit, onRequestFolderPicker: (BrowserMode) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by ConvertServiceManager.state.collectAsState()
    var tuneMenuOpen by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    LaunchedEffect(st.logList.size) {
        if (st.logList.isNotEmpty()) listState.animateScrollToItem(0)
    }

    Column(
        Modifier.fillMaxSize().padding(top = 74.dp, start = 12.dp, end = 12.dp, bottom = 14.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            Modifier.fillMaxWidth().height(80.dp).clip(Blob2Shape).background(BlobGradient)
                .clickable {
                    val srcFolder = SettingsManager.getFolderPath(context, "folder_json", "")
                    val destFolder = SettingsManager.getFolderPath(context, "folder_convert", "").ifBlank { srcFolder }
                    if (srcFolder.isBlank()) {
                        onToast("اختر مجلد مصدر JSON أولاً من الإعدادات")
                        return@clickable
                    }
                    scope.launch {
                        val items = FileOperations.listJsonFiles(context, srcFolder)
                        if (items.isEmpty()) onToast("لا توجد ملفات JSON في المجلد المصدر")
                        else {
                            ConvertServiceManager.startConverting(context, items, destFolder)
                            onToast("بدأت عملية التحويل السريع...")
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Default.Autorenew, null, tint = Color.White, modifier = Modifier.size(24.dp))
                Text("بدء التحويل إلى WebP", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
            }
        }

        Card(Modifier.fillMaxWidth().height(42.dp), colors = CardDefaults.cardColors(containerColor = CardGlassBackground), shape = RoundedCornerShape(15.dp)) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(st.activeName.ifBlank { "—" }, color = Color(0xFF5EEAD4), fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
        }

        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = CardGlassBackground), shape = RoundedCornerShape(15.dp)) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BoxWithConstraints(Modifier.weight(1f).height(26.dp), contentAlignment = Alignment.CenterStart) {
                    LinearProgressIndicator(
                        progress = { st.progress / 100f },
                        modifier = Modifier.fillMaxWidth().height(15.dp).clip(CircleShape),
                        color = Color(0xFF00E5C3),
                        trackColor = Color(0x88080C12)
                    )
                    Text("⚙️", fontSize = 17.sp, modifier = Modifier.offset(x = (maxWidth - 24.dp) * (st.progress / 100f)))
                }
                Box(Modifier.size(54.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawCircle(Color(0xFF1B2B3E), style = Stroke(5.dp.toPx()))
                        drawArc(PurpleRingColor, -90f, (st.progress / 100f) * 360f, false, style = Stroke(5.5.dp.toPx(), cap = StrokeCap.Round))
                    }
                    Text("${st.progress}%", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) {
                Button(
                    onClick = { tuneMenuOpen = true },
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF17202B)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.Tune, null, tint = Color(0xFF00D4B4), modifier = Modifier.size(18.dp))
                        Text("ضبط التحويل", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
                DropdownMenu(tuneMenuOpen, { tuneMenuOpen = false }, Modifier.background(Color(0xFF141820))) {
                    DropdownMenuItem(
                        text = { Text("جودة عالية وسريعة (85%)", color = if (ConvertServiceManager.quality == 85) Color(0xFF5EEAD4) else Color.White) },
                        onClick = { ConvertServiceManager.quality = 85; tuneMenuOpen = false; onToast("تم ضبط الجودة 85%") }
                    )
                    DropdownMenuItem(
                        text = { Text("جودة فائقة وصغيرة (70%)", color = if (ConvertServiceManager.quality == 70) Color(0xFF5EEAD4) else Color.White) },
                        onClick = { ConvertServiceManager.quality = 70; tuneMenuOpen = false; onToast("تم ضبط الجودة 70%") }
                    )
                    DropdownMenuItem(
                        text = { Text("أعلى ضغط ممكن (50%)", color = if (ConvertServiceManager.quality == 50) Color(0xFF5EEAD4) else Color.White) },
                        onClick = { ConvertServiceManager.quality = 50; tuneMenuOpen = false; onToast("تم ضبط الجودة 50%") }
                    )
                    DropdownMenuItem(
                        text = { Text("الإطارات: 18 fps", color = Color.White) },
                        onClick = { ConvertServiceManager.fps = 18; tuneMenuOpen = false; onToast("تم ضبط FPS إلى 18") }
                    )
                    DropdownMenuItem(
                        text = { Text("الإطارات: 24 fps (أسرع وأنعش)", color = Color.White) },
                        onClick = { ConvertServiceManager.fps = 24; tuneMenuOpen = false; onToast("تم ضبط FPS إلى 24") }
                    )
                }
            }
            Button(
                onClick = { onRequestFolderPicker(BrowserMode.PICK_CONVERT_FOLDER) },
                modifier = Modifier.weight(1f).height(46.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00C4A7)),
                shape = RoundedCornerShape(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.FolderOpen, null, tint = Color.White, modifier = Modifier.size(18.dp))
                    Text("فتح مجلد الحفظ", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
        }

        Card(Modifier.fillMaxWidth().height(235.dp), colors = CardDefaults.cardColors(containerColor = CardGlassBackground), shape = RoundedCornerShape(15.dp)) {
            Column(Modifier.padding(10.dp)) {
                Text("سجل عمليات التحويل إلى WebP", fontWeight = FontWeight.Bold, fontSize = 12.5.sp, color = Color.White, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                HorizontalDivider(color = Color(0x1FFFFFFF), modifier = Modifier.padding(vertical = 4.dp))
                LazyColumn(state = listState, modifier = Modifier.weight(1f)) {
                    items(st.logList.reversed()) { entry ->
                        Text(
                            "${if (entry.success) "✓" else "✕"} ${entry.label}",
                            fontSize = 11.5.sp,
                            color = if (entry.success) SuccessGreen else ErrorPink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                HorizontalDivider(color = Color(0x1FFFFFFF), modifier = Modifier.padding(vertical = 4.dp))
                Text("نجح ${st.okCount} · فشل ${st.failCount}", fontSize = 11.sp, color = Color.LightGray, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}
