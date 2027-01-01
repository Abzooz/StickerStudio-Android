package com.abzooz.stickerstudio

import android.content.Intent
import android.net.Uri
import android.os.Environment
import androidx.documentfile.provider.DocumentFile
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
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.airbnb.lottie.compose.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

enum class ScreenType { HOME, TELEGRAM_DOWNLOAD, GALLERY, FOLDER_GRID, SINGLE_VIEWER, EDITOR, SETTINGS, CONVERT, USE_STICKERS, WHATSAPP_PACKS }
enum class BrowserMode { VIEW_FOLDER, PICK_DEST_COPY, PICK_DEST_MOVE, PICK_SETTING_FOLDER, PICK_EDITOR_SAVE_COPY, PICK_CONVERT_JSON_FOLDER, PICK_CONVERT_FOLDER, PICK_WHATSAPP_FOLDER }

@Composable
fun AppNavigation(onFinishApp: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val navStack = remember { mutableStateListOf(ScreenType.HOME) }
    var currentFolder by remember { mutableStateOf("") }
    var whatsAppFolderPath by remember { mutableStateOf("") }
    var whatsAppImportTick by remember { mutableIntStateOf(0) }
    var whatsAppViewedPackId by remember { mutableStateOf<String?>(null) }
    var isFavGrid by remember { mutableStateOf(false) }
    var viewerItems by remember { mutableStateOf<List<StickerFileItem>>(emptyList()) }
    val folderGridState = rememberLazyGridState()
    val folderListState = rememberLazyListState()
    val folderItemsState = remember { mutableStateOf<List<StickerFileItem>>(emptyList()) }
    var viewerStartIdx by remember { mutableIntStateOf(0) }
    var lastViewedIdx by remember { mutableIntStateOf(-1) }
    var isGridSelectionMode by remember { mutableStateOf(false) }
    var clearGridSelectionTick by remember { mutableIntStateOf(0) }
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
    var convertingExitDialog by remember { mutableStateOf(false) }
    var toastMsg by remember { mutableStateOf<String?>(null) }
    var toastSeq by remember { mutableIntStateOf(0) }
    val toast: (String) -> Unit = { m -> toastMsg = m; toastSeq++ }
    LaunchedEffect(toastSeq) { if (toastMsg != null) { delay(2300); toastMsg = null } }

    val lifecycleOwner = LocalLifecycleOwner.current
    var isAppInForeground by remember { mutableStateOf(true) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    isAppInForeground = true
                    gridReload++
                }
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    // تجميد كل شيء فوراً عند الخروج للهوم أو قفل الشاشة
                    isAppInForeground = false
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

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

    val whatsappLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        toast("تمت العملية مع واتساب")
    }

    val convertPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val dest = SettingsManager.getFolderPath(context, "folder_convert", "")
            .ifBlank { File(Environment.getExternalStorageDirectory(), "Download/StickerStudio_Converted").absolutePath }
        scope.launch {
            try { toast("تم التحويل وحفظ الملف: ${StickerConverter.convertPickedUriAndSave(context, uri, dest)}") }
            catch (e: Exception) { toast(e.message ?: "تعذر تحويل الملف") }
        }
    }

    // حالات شاشة التحويل من مجلد
    var isFolderConvertingActive by remember { mutableStateOf(false) }
    var convertProgress by remember { mutableIntStateOf(0) }
    var convertStatusText by remember { mutableStateOf("اختر مجلداً لبدء التحويل") }
    var convertLogs by remember { mutableStateOf<List<LogEntry>>(emptyList()) }
    var convertOk by remember { mutableIntStateOf(0) }
    var convertFail by remember { mutableIntStateOf(0) }
    var convertJob by remember { mutableStateOf<Job?>(null) }
    var webpQuality by remember { mutableIntStateOf(SettingsManager.getWebpQuality(context)) }
    var webpFps by remember { mutableIntStateOf(SettingsManager.getWebpFps(context)) }

    fun startFolderConversion(folderPath: String, isUri: Boolean) {
        convertJob?.cancel()
        convertJob = scope.launch {
            isFolderConvertingActive = true
            convertProgress = 0
            convertOk = 0
            convertFail = 0
            convertLogs = emptyList()
            convertStatusText = "جاري فحص المجلد..."

            try {
                val filesToConvert: List<StickerFileItem> = if (isUri) {
                    val doc = DocumentFile.fromTreeUri(context, Uri.parse(folderPath))
                    doc?.listFiles()?.filter {
                        val n = it.name?.lowercase() ?: ""
                        !it.isDirectory && (n.endsWith(".json") || n.endsWith(".tgs"))
                    }?.map {
                        StickerFileItem(it.name ?: "sticker", it.uri.toString(), true, it.length(), it.lastModified())
                    } ?: emptyList()
                } else {
                    val dir = File(folderPath)
                    dir.listFiles()?.filter {
                        val n = it.name.lowercase()
                        it.isFile && (n.endsWith(".json") || n.endsWith(".tgs"))
                    }?.map {
                        StickerFileItem(it.name, it.absolutePath, false, it.length(), it.lastModified())
                    } ?: emptyList()
                }

                if (filesToConvert.isEmpty()) {
                    convertStatusText = "المجلد لا يحتوي على ملصقات JSON أو TGS"
                    toast("لم يتم العثور على ملصقات في المجلد")
                    return@launch
                }

                val total = filesToConvert.size
                val folderName = SettingsManager.getFolderDisplayName(folderPath)
                FolderConversionNotification.showProgress(context, folderName, 0, total, 0, 0)
                convertStatusText = "جاري تحويل 0 من $total..."
                val doneCount = AtomicInteger(0)
                val okCounter = AtomicInteger(0)
                val failCounter = AtomicInteger(0)
                val syncedLogs = Collections.synchronizedList(mutableListOf<LogEntry>())
                val semaphore = Semaphore(3)

                val destBase = SettingsManager.getFolderPath(context, "folder_convert", "")
                    .ifBlank { File(Environment.getExternalStorageDirectory(), "Download/StickerStudio_WebP").absolutePath }
                val finalDest = JsonToWebpConverter.prepareOutputSubFolder(context, destBase, folderName)

                coroutineScope {
                    val tasks = filesToConvert.map { item ->
                        async(Dispatchers.Default) {
                            semaphore.withPermit {
                                coroutineContext.ensureActive()
                                val baseName = item.name.substringBeforeLast('.', item.name)
                                try {
                                    if (item.name.endsWith(".tgs", ignoreCase = true)) {
                                        val bytes = if (item.isUri) {
                                            context.contentResolver.openInputStream(Uri.parse(item.path))?.use { it.readBytes() }
                                        } else File(item.path).readBytes()
                                        if (bytes != null) {
                                            StickerConverter.convertBytesToLottieJson(context, bytes, item.name, baseName)
                                            JsonToWebpConverter.convertUriToWebpAndSave(
                                                context = context,
                                                uri = if (item.isUri) Uri.parse(item.path) else Uri.fromFile(File(item.path)),
                                                destFolder = finalDest,
                                                outputSize = 512,
                                                quality = webpQuality,
                                                fps = webpFps
                                            )
                                            okCounter.incrementAndGet()
                                            syncedLogs.add(LogEntry("$baseName.webp", true))
                                        } else throw IllegalStateException("خطأ قراءة")
                                    } else {
                                        JsonToWebpConverter.convertStickerItemToWebp(
                                            context = context,
                                            item = item,
                                            destFolder = finalDest,
                                            outputSize = 512,
                                            quality = webpQuality,
                                            fps = webpFps
                                        )
                                        okCounter.incrementAndGet()
                                        syncedLogs.add(LogEntry("$baseName.webp", true))
                                    }
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (_: Exception) {
                                    failCounter.incrementAndGet()
                                    syncedLogs.add(LogEntry(item.name, false))
                                } finally {
                                    val curDone = doneCount.incrementAndGet()
                                    convertProgress = ((curDone * 100) / total.coerceAtLeast(1)).coerceIn(0, 100)
                                    convertOk = okCounter.get()
                                    convertFail = failCounter.get()
                                    convertLogs = synchronized(syncedLogs) { syncedLogs.toList() }
                                    convertStatusText = "جاري تحويل $curDone من $total ملصق..."
                                    FolderConversionNotification.showProgress(context, folderName, curDone, total, okCounter.get(), failCounter.get())
                                }
                            }
                        }
                    }
                    tasks.awaitAll()
                }
                convertStatusText = "اكتمل التحويل (نجح $convertOk · فشل $convertFail)"
                FolderConversionNotification.showComplete(context, folderName, total, convertOk, convertFail)
                toast("اكتمل التحويل: نجح $convertOk من $total")
            } catch (ce: CancellationException) {
                convertStatusText = "تم إيقاف التحويل"
                FolderConversionNotification.showCancelled(context)
                throw ce
            } catch (e: Exception) {
                convertStatusText = "تعذر إكمال التحويل"
                FolderConversionNotification.showFailed(context, e.message ?: "حدث خطأ")
                toast(e.message ?: "تعذر إكمال التحويل")
            } finally {
                isFolderConvertingActive = false
                convertJob = null
            }
        }
    }

    var showConvertDialog by remember { mutableStateOf(false) }
    var convertingLabel by remember { mutableStateOf<String?>(null) }
    var convertingProgress by remember { mutableFloatStateOf(0f) }
    var isConvertingActive by remember { mutableStateOf(false) }
    var webpOutputSize by remember { mutableIntStateOf(512) }
    var convertingOkCount by remember { mutableIntStateOf(0) }
    var convertingFailCount by remember { mutableIntStateOf(0) }
    var webpConversionJob by remember { mutableStateOf<Job?>(null) }
    var pendingWebpUris by remember { mutableStateOf<List<Uri>>(emptyList()) }

    val startWebpConversion: (List<Uri>, String) -> Unit = { uris, dest ->
        webpConversionJob?.cancel()
        webpConversionJob = scope.launch {
            isConvertingActive = true
            val total = uris.size
            val doneCount = AtomicInteger(0)
            val okCount = AtomicInteger(0)
            val failCount = AtomicInteger(0)
            val semaphore = Semaphore(3)
            convertingOkCount = 0
            convertingFailCount = 0
            convertingLabel = "جاري التحويل (0 / $total)..."
            convertingProgress = 0f
            try {
                coroutineScope {
                    val tasks = uris.map { uri ->
                        async(Dispatchers.Default) {
                            semaphore.withPermit {
                                coroutineContext.ensureActive()
                                try {
                                    JsonToWebpConverter.convertUriToWebpAndSave(
                                        context = context,
                                        uri = uri,
                                        destFolder = dest,
                                        outputSize = webpOutputSize,
                                        quality = webpQuality,
                                        fps = webpFps
                                    )
                                    okCount.incrementAndGet()
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (_: Exception) {
                                    failCount.incrementAndGet()
                                } finally {
                                    val curDone = doneCount.incrementAndGet()
                                    convertingProgress = curDone.toFloat() / total.coerceAtLeast(1)
                                    convertingOkCount = okCount.get()
                                    convertingFailCount = failCount.get()
                                    convertingLabel = "جاري تحويل $curDone / $total..."
                                }
                            }
                        }
                    }
                    tasks.awaitAll()
                }
                toast("اكتمل التحويل: نجاح ${okCount.get()} · فشل ${failCount.get()}")
            } catch (_: CancellationException) {
                toast("تم إيقاف التحويل: نجاح ${okCount.get()} · فشل ${failCount.get()}")
            } finally {
                convertingLabel = null
                isConvertingActive = false
                webpConversionJob = null
            }
        }
    }

    val jsonToWebpPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        pendingWebpUris = uris
        browserMode = BrowserMode.PICK_CONVERT_JSON_FOLDER
        browserOpen = true
    }

    val screen = navStack.last()
    val handleBack: () -> Unit = {
        when {
            exitDialog -> exitDialog = false
            runningExitDialog -> runningExitDialog = false
            convertingExitDialog -> convertingExitDialog = false
            browserOpen -> browserOpen = false
            screen == ScreenType.WHATSAPP_PACKS && whatsAppViewedPackId != null -> {
                whatsAppViewedPackId = null
            }
            isFolderConvertingActive || isConvertingActive -> convertingExitDialog = true
            screen == ScreenType.TELEGRAM_DOWNLOAD && (dlState.isRunning || dlState.queue.any { it.status == QueueItemStatus.WAITING }) -> runningExitDialog = true
            // إذا كان المستخدم في وضع التحديد داخل المجلد، يتم إلغاء التحديد فقط:
            screen == ScreenType.FOLDER_GRID && isGridSelectionMode -> {
                clearGridSelectionTick++
            }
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
            val shouldPauseSmoke = !isAppInForeground || screen == ScreenType.FOLDER_GRID || screen == ScreenType.GALLERY
                SmokeBackground(isPaused = shouldPauseSmoke) {
                Box(Modifier.fillMaxSize()) {
                    when (screen) {
                        ScreenType.HOME -> HomeScreen(
                            onDownload = { navStack.add(ScreenType.TELEGRAM_DOWNLOAD) },
                            onConvert = { navStack.add(ScreenType.CONVERT) },
                            onGallery = { navStack.add(ScreenType.GALLERY) },
                            onUseStickers = { navStack.add(ScreenType.USE_STICKERS) }
                        )
                        ScreenType.USE_STICKERS -> UseStickersScreen(
                            onSelectWhatsApp = {
                                whatsAppFolderPath = ""
                                whatsAppViewedPackId = null
                                navStack.add(ScreenType.WHATSAPP_PACKS)
                            }
                        )
                        ScreenType.WHATSAPP_PACKS -> WhatsAppPacksScreen(
                            importFolderPath = whatsAppFolderPath,
                            importTick = whatsAppImportTick,
                            viewedPackId = whatsAppViewedPackId,
                            onViewedPackChange = { whatsAppViewedPackId = it },
                            onPickNewFolder = {
                                browserMode = BrowserMode.PICK_WHATSAPP_FOLDER
                                browserOpen = true
                            },
                            onToast = toast,
                            onInstallPack = { pack ->
                                try {
                                    val intent = WhatsAppStickerBridge.createInstallIntent(context, pack)
                                    whatsappLauncher.launch(intent)
                                } catch (_: Exception) {
                                    toast("تطبيق واتساب غير مثبت على جهازك")
                                }
                            }
                        )
                        ScreenType.TELEGRAM_DOWNLOAD -> TelegramDownloadScreen(toast)
                        ScreenType.GALLERY -> GalleryScreen(
                            onOpenFolder = { browserMode = BrowserMode.VIEW_FOLDER; browserOpen = true },
                            onOpenFav = { isFavGrid = true; currentFolder = "الملصقات المفضلة"; navStack.add(ScreenType.FOLDER_GRID) },
                            onOpenFavFolder = { fPath ->
                                isFavGrid = false
                                currentFolder = fPath
                                navStack.add(ScreenType.FOLDER_GRID)
                            }
                        )
                        ScreenType.FOLDER_GRID -> FolderGridScreen(
                            folderPath = currentFolder,
                            isFavoritesMode = isFavGrid,
                            reloadTick = gridReload,
                            itemsState = folderItemsState,
                            gridState = folderGridState,
                            listState = folderListState,
                            isAppInForeground = isAppInForeground,
                            targetScrollIndex = lastViewedIdx,
                            onTargetScrolled = { lastViewedIdx = -1 },
    clearSelectionTick = clearGridSelectionTick,
    onSelectionModeChanged = { isGridSelectionMode = it },
                            onToast = toast,
                            onOpenSticker = { items, idx ->
                                viewerItems = items; viewerStartIdx = idx; lastViewedIdx = idx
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
                            onPageChanged = { page -> lastViewedIdx = page },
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
                        ScreenType.CONVERT -> ConvertStickersScreen(
                            isConverting = isFolderConvertingActive,
                            progress = convertProgress,
                            statusText = convertStatusText,
                            logs = convertLogs,
                            okCount = convertOk,
                            failCount = convertFail,
                            quality = webpQuality,
                            fps = webpFps,
                            onQualityChange = {
                                webpQuality = it
                                SettingsManager.setWebpQuality(context, it)
                            },
                            onFpsChange = {
                                webpFps = it
                                SettingsManager.setWebpFps(context, it)
                            },
                            onPickFolderClick = {
                                browserMode = BrowserMode.PICK_CONVERT_FOLDER
                                browserOpen = true
                            }
                        )
                    }

                    val title = when (screen) {
                        ScreenType.USE_STICKERS -> "استخدام الملصقات"
                        ScreenType.WHATSAPP_PACKS -> "حزم ملصقات واتساب"
                        ScreenType.TELEGRAM_DOWNLOAD -> "تحميل ملصقات تيليجرام"
                        ScreenType.GALLERY -> "معرض الملصقات"
                        ScreenType.FOLDER_GRID -> if (isFavGrid) "الملصقات المفضلة" else SettingsManager.getFolderDisplayName(currentFolder)
                        ScreenType.SINGLE_VIEWER -> currentViewerTitle.ifBlank { "عرض الملصق" }
                        ScreenType.EDITOR -> editorItem?.name ?: "المحرر"
                        ScreenType.SETTINGS -> "الإعدادات"
                        ScreenType.CONVERT -> "تحويل الملصقات"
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
                            modifier = Modifier.align(AbsoluteAlignment.TopLeft).absolutePadding(top = 24.dp, left = 36.dp).size(48.dp).clip(CircleShape).background(BlobGradient)
                        ) { Icon(Icons.Default.Settings, "الإعدادات", tint = Color.White) }
                    }

                    IconButton(
                        onClick = handleBack,
                        modifier = Modifier.align(AbsoluteAlignment.BottomRight).absolutePadding(bottom = 24.dp, right = 36.dp).size(48.dp).clip(CircleShape).background(BlobGradient)
                    ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "رجوع", tint = Color.White) }

                    if (browserOpen) {
                        InternalFileBrowserOverlay(browserMode, { browserOpen = false }, toast) { chosen, isUri ->
                            browserOpen = false
                            when (browserMode) {
                                BrowserMode.VIEW_FOLDER -> {
                                    val hasJsonStickers = if (isUri) {
                                        DocumentFile.fromTreeUri(context, Uri.parse(chosen))
                                            ?.listFiles()
                                            ?.any { it.isFile && (it.name?.endsWith(".json", ignoreCase = true) == true) } == true
                                    } else {
                                        File(chosen).listFiles()
                                            ?.any { it.isFile && it.extension.equals("json", ignoreCase = true) } == true
                                    }
                                    if (!hasJsonStickers) {
                                        toast("لا توجد ملصقات JSON لعرضها في هذا المجلد")
                                    } else {
                                        SettingsManager.addViewedFolder(context, ViewedFolderEntry(SettingsManager.getFolderDisplayName(chosen), chosen, isUri))
                                        isFavGrid = false; currentFolder = chosen
                                        if (navStack.lastOrNull() != ScreenType.FOLDER_GRID) navStack.add(ScreenType.FOLDER_GRID) else gridReload++
                                    }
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
                                BrowserMode.PICK_EDITOR_SAVE_COPY -> {
                                    pendingEdCopy?.let { (fn, ct) ->
                                        scope.launch {
                                            val nm = FileOperations.saveTextAsCopy(context, chosen, fn, ct)
                                            toast(if (nm != null) "تم حفظ النسخة: $nm" else "تعذر الحفظ")
                                        }
                                    }
                                    pendingEdCopy = null
                                }
                                BrowserMode.PICK_CONVERT_JSON_FOLDER -> {
                                    val selectedUris = pendingWebpUris
                                    pendingWebpUris = emptyList()
                                    if (selectedUris.isNotEmpty()) startWebpConversion(selectedUris, chosen)
                                }
                                BrowserMode.PICK_CONVERT_FOLDER -> {
                                    startFolderConversion(chosen, isUri)
                                }
                                BrowserMode.PICK_WHATSAPP_FOLDER -> {
                                    whatsAppFolderPath = chosen
                                    whatsAppImportTick++
                                    if (navStack.lastOrNull() != ScreenType.WHATSAPP_PACKS) {
                                        navStack.add(ScreenType.WHATSAPP_PACKS)
                                    }
                                }
                            }
                        }
                    }

                    if (showConvertDialog) {
                        AlertDialog(
                            onDismissRequest = { showConvertDialog = false },
                            title = { Text("ضبط تحويل الملصقات", fontWeight = FontWeight.Bold) },
                            text = {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text("حجم الإخراج:", color = Color.LightGray, fontSize = 12.sp)
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        listOf(256, 512).forEach { size ->
                                            FilterChip(
                                                selected = webpOutputSize == size,
                                                onClick = { webpOutputSize = size },
                                                label = { Text("$size × $size") },
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                    Button(
                                        onClick = {
                                            showConvertDialog = false
                                            jsonToWebpPicker.launch(arrayOf("application/json", "text/plain", "application/octet-stream", "*/*"))
                                        },
                                        modifier = Modifier.fillMaxWidth().height(46.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00C4A7)),
                                        shape = RoundedCornerShape(12.dp)
                                    ) { Text("اختيار ملفات JSON ثم مجلد الحفظ", fontWeight = FontWeight.Bold) }

                                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text("الجودة:", fontSize = 12.sp, color = Color.LightGray)
                                            Text("$webpQuality%", fontSize = 12.sp, color = Color(0xFF00D4B4), fontWeight = FontWeight.Bold)
                                        }
                                        Slider(
                                            value = webpQuality.toFloat(),
                                            onValueChange = { webpQuality = it.toInt() },
                                            valueRange = 10f..100f,
                                            steps = 17
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            listOf(25, 40, 55, 70, 85).forEach { q ->
                                                FilterChip(webpQuality == q, { webpQuality = q }, { Text("$q%", fontSize = 10.sp) }, modifier = Modifier.weight(1f))
                                            }
                                        }
                                    }

                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text("الإطارات:", fontSize = 12.sp, color = Color.LightGray)
                                        listOf(12, 15, 18, 24).forEach { f ->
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

                    if (convertingExitDialog) Dialog({ convertingExitDialog = false }) {
                        val folderConversion = isFolderConvertingActive
                        Card(
                            Modifier.fillMaxWidth(0.92f),
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(containerColor = Color(0xF512161E)),
                            border = BorderStroke(1.5.dp, Color(0xFF00D4B4))
                        ) {
                            Column(Modifier.padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                Text("عملية تحويل جارية", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    if (folderConversion) "تحويل المجلد مستمر. هل تريد إلغاء التحويل أم الرجوع وتركه يكمل في الخلفية؟"
                                    else "هناك عملية تحويل ملصقات قيد التنفيذ، هل تريد إيقافها أم المتابعة؟",
                                    color = Color(0xFFD7DDF2), fontSize = 13.5.sp, textAlign = TextAlign.Center
                                )
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Button(
                                        {
                                            convertingExitDialog = false
                                            if (folderConversion && navStack.size > 1) navStack.removeAt(navStack.size - 1)
                                        },
                                        Modifier.weight(1f).height(46.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00C4A7))
                                    ) {
                                        Text(if (folderConversion) "إكمال بالخلفية" else "متابعة", fontSize = 13.sp)
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Button(
                                        {
                                            if (folderConversion) convertJob?.cancel() else webpConversionJob?.cancel()
                                            convertingExitDialog = false
                                        },
                                        Modifier.weight(1f).height(46.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444))
                                    ) {
                                        Text("إلغاء التحويل", fontSize = 13.sp)
                                    }
                                }
                            }
                        }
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
                                    Text("نجاح: $convertingOkCount   ·   فشل: $convertingFailCount", color = Color.White, fontSize = 13.sp)
                                    OutlinedButton(
                                        onClick = { webpConversionJob?.cancel() },
                                        modifier = Modifier.fillMaxWidth(),
                                        border = BorderStroke(1.dp, Color(0xFFEF4444))
                                    ) { Text("إيقاف التحويل", color = Color(0xFFFF7777)) }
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

// ----------------------------------------------------
// شاشة تحويل الملصقات الجديدة المستقلة (مطابقة للرسمة التوضيحية)
// ----------------------------------------------------
@Composable
fun ConvertStickersScreen(
    isConverting: Boolean,
    progress: Int,
    statusText: String,
    logs: List<LogEntry>,
    okCount: Int,
    failCount: Int,
    quality: Int,
    fps: Int,
    onQualityChange: (Int) -> Unit,
    onFpsChange: (Int) -> Unit,
    onPickFolderClick: () -> Unit
) {
    var showSettingsDialog by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .padding(top = 78.dp, start = 14.dp, end = 14.dp, bottom = 14.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. الزر البيضاوي الكبير (فتح مجلد للتحويل)
        Box(
            Modifier
                .fillMaxWidth()
                .height(82.dp)
                .clip(Blob2Shape)
                .background(BlobGradient)
                .clickable(enabled = !isConverting) { onPickFolderClick() },
            contentAlignment = Alignment.Center
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Default.FolderOpen, null, tint = Color.White, modifier = Modifier.size(24.dp))
                Text("فتح مجلد للتحويل", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
            }
        }

        // 2. زر إعدادات التحويل الدائري (أسفل الزر البيضاوي جهة اليمين)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Start
        ) {
            IconButton(
                onClick = { showSettingsDialog = true },
                enabled = !isConverting,
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(TealGradient)
            ) {
                Icon(Icons.Default.Tune, "إعدادات التحويل", tint = Color.White, modifier = Modifier.size(22.dp))
            }
        }

        // 3. شريط التقدم والدائرة (الخط الأخضر والدائرة الخضراء للنسبة)
        Card(
            Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = CardGlassBackground),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, Color(0x33FFE096))
        ) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // شريط التقدم بنفس ترتيب وأبعاد شاشة التحميل
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    BoxWithConstraints(Modifier.fillMaxWidth().height(26.dp), contentAlignment = Alignment.CenterStart) {
                        LinearProgressIndicator(
                            progress = { progress / 100f },
                            modifier = Modifier.fillMaxWidth().height(15.dp).clip(CircleShape),
                            color = Color(0xFF00E5C3),
                            trackColor = Color(0x88080C12)
                        )
                        Text(
                            "🏃🏻",
                            fontSize = 19.sp,
                            modifier = Modifier.offset(x = (maxWidth - 24.dp) * (progress / 100f))
                        )
                    }
                    Text(
                        text = statusText,
                        color = Color(0xFF9FF7E8),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // دائرة النسبة على يسار الشريط مثل شاشة التحميل
                Box(Modifier.size(54.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawCircle(Color(0xFF1B2B3E), style = Stroke(5.dp.toPx()))
                        drawArc(PurpleRingColor, -90f, (progress / 100f) * 360f, false, style = Stroke(5.5.dp.toPx(), cap = StrokeCap.Round))
                    }
                    Text("$progress%", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
                }
            }
        }

        // 4. مربع السجل الصغير (مطابق لسجل شاشة التحميل: ارتفاع 225dp ونفس أسلوب العرض والخطوط)
        val listState = rememberLazyListState()
        LaunchedEffect(logs.size) {
            if (logs.isNotEmpty()) listState.animateScrollToItem(logs.size - 1)
        }
        Card(
            Modifier
                .fillMaxWidth()
                .height(225.dp),
            colors = CardDefaults.cardColors(containerColor = CardGlassBackground),
            shape = RoundedCornerShape(15.dp),
            border = BorderStroke(1.dp, Color(0x22FFFFFF))
        ) {
            Column(Modifier.padding(8.dp)) {
                Text(
                    text = "سجل التحويل",
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
                HorizontalDivider(color = Color(0x1FFFFFFF), modifier = Modifier.padding(vertical = 4.dp))
                LazyColumn(state = listState, modifier = Modifier.weight(1f)) {
                    items(logs) { e ->
                        Text(
                            text = "${if (e.success) "✓" else "✕"} ${e.label}",
                            fontSize = 11.sp,
                            color = if (e.success) SuccessGreen else ErrorPink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                HorizontalDivider(color = Color(0x1FFFFFFF), modifier = Modifier.padding(vertical = 4.dp))
                Text(
                    text = "نجح $okCount · فشل $failCount",
                    fontSize = 11.sp,
                    color = Color.LightGray,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    // نافذة إعدادات الجودة والإطارات المنبثقة من الزر الدائري
    if (showSettingsDialog) {
        AlertDialog(
            onDismissRequest = { showSettingsDialog = false },
            title = { Text("إعدادات تحويل الملصقات", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("الجودة:", fontSize = 12.5.sp, color = Color.LightGray)
                            Text("$quality%", fontSize = 12.5.sp, color = Color(0xFF00D4B4), fontWeight = FontWeight.Bold)
                        }
                        Slider(
                            value = quality.toFloat(),
                            onValueChange = { onQualityChange(it.toInt()) },
                            valueRange = 10f..100f,
                            steps = 17
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            listOf(25, 40, 55, 70, 85).forEach { q ->
                                FilterChip(
                                    selected = quality == q,
                                    onClick = { onQualityChange(q) },
                                    label = { Text("$q%", fontSize = 10.sp) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("الإطارات:", fontSize = 12.5.sp, color = Color.LightGray)
                        listOf(12, 15, 18, 24).forEach { f ->
                            FilterChip(
                                selected = fps == f,
                                onClick = { onFpsChange(f) },
                                label = { Text("$f fps", fontSize = 11.sp) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { showSettingsDialog = false },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00C4A7))
                ) { Text("تم") }
            },
            containerColor = Color(0xFF161A22)
        )
    }
}

@Composable
fun HomeScreen(
    onDownload: () -> Unit,
    onConvert: () -> Unit,
    onGallery: () -> Unit,
    onUseStickers: () -> Unit
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.widthIn(max = 420.dp).padding(16.dp)
        ) {
            // 1. زر تحميل الملصقات
            Box(Modifier.fillMaxWidth(0.92f).height(80.dp).clip(Blob2Shape).background(BlobGradient).clickable { onDownload() }, contentAlignment = Alignment.Center) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Default.Download, null, tint = Color.White, modifier = Modifier.size(24.dp))
                    Text("تحميل ملصقات", fontSize = 21.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                }
            }

            // 2. زرا التحويل والمعرض
            Row(Modifier.fillMaxWidth(0.92f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.weight(1f).height(74.dp).clip(Blob2Shape).background(BlobGradient).clickable { onConvert() }, contentAlignment = Alignment.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Icon(Icons.Default.Autorenew, null, tint = Color.White, modifier = Modifier.size(19.dp))
                        Text("تحويل الملصقات", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }
                Box(Modifier.weight(1f).height(74.dp).clip(Blob2Shape).background(BlobGradient).clickable { onGallery() }, contentAlignment = Alignment.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Icon(Icons.Default.PhotoLibrary, null, tint = Color.White, modifier = Modifier.size(19.dp))
                        Text("معرض الملصقات", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }
            }

            // 3. [الزر الرابع الجديد]: استخدام الملصقات بنفس الشكل واللون تماماً
            Box(Modifier.fillMaxWidth(0.92f).height(80.dp).clip(Blob2Shape).background(BlobGradient).clickable { onUseStickers() }, contentAlignment = Alignment.Center) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Default.Chat, null, tint = Color.White, modifier = Modifier.size(22.dp))
                    Text("استخدام الملصقات", fontSize = 21.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                }
            }
        }
    }
}
@Composable
fun GalleryScreen(
    onOpenFolder: () -> Unit,
    onOpenFav: () -> Unit,
    onOpenFavFolder: (String) -> Unit
) {
    val context = LocalContext.current
    var favFolders by remember { mutableStateOf(FavoritesManager.getFavoriteFolders(context)) }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .widthIn(max = 330.dp)
                .padding(top = 92.dp, start = 16.dp, end = 16.dp, bottom = 16.dp)
        ) {
            Box(Modifier.fillMaxWidth().height(78.dp).clip(Blob2Shape).background(BlobGradient).clickable { onOpenFolder() }, contentAlignment = Alignment.Center) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.FolderOpen, null, tint = Color.White, modifier = Modifier.size(22.dp))
                    Text("فتح مجلد", fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                }
            }
            Box(Modifier.fillMaxWidth().height(78.dp).clip(Blob2Shape).background(BlobGradient).clickable { onOpenFav() }, contentAlignment = Alignment.Center) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Star, null, tint = Color.White, modifier = Modifier.size(22.dp))
                    Text("الملصقات المفضلة", fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                }
            }

            Spacer(Modifier.height(6.dp))

            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = CardGlassBackground),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, Color(0x3300D4B4))
            ) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.FolderSpecial, null, tint = GoldStarColor, modifier = Modifier.size(18.dp))
                        Text("المجلدات المفضلة", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Spacer(Modifier.weight(1f))
                        Text("${favFolders.size}", color = Color(0xFF5EEAD4), fontSize = 11.5.sp)
                    }

                    if (favFolders.isEmpty()) {
                        Box(Modifier.fillMaxWidth().height(75.dp), contentAlignment = Alignment.Center) {
                            Text("لم تقم بإضافة مجلدات للمفضلة بعد", color = Color.Gray, fontSize = 12.sp)
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().heightIn(max = 168.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            items(favFolders) { path ->
                                val name = SettingsManager.getFolderDisplayName(path)
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(44.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color(0x3300D4B4))
                                        .clickable { onOpenFavFolder(path) }
                                        .padding(horizontal = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(Icons.Default.Folder, null, tint = GoldStarColor, modifier = Modifier.size(18.dp))
                                    Text(name, color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    IconButton(
                                        onClick = {
                                            FavoritesManager.toggleFolderFavorite(context, path)
                                            favFolders = FavoritesManager.getFavoriteFolders(context)
                                        },
                                        modifier = Modifier.size(24.dp)
                                    ) {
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
                            text = { Text("JSON (تحويل TGS إلى JSON فقط)", color = Color.White) },
                            trailingIcon = { if (saveJson) Icon(Icons.Default.Check, null, tint = SuccessGreen) },
                            onClick = { if (!saveJson || saveOrig) saveJson = !saveJson else onToast("اختر صيغة واحدة على الأقل") }
                        )
                        DropdownMenuItem(
                            text = { Text("الأصل (حفظ الحزمة الأصلية كما هي)", color = Color.White) },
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
            val dlListState = rememberLazyListState()
            LaunchedEffect(st.dlLog.size) {
                if (st.dlLog.isNotEmpty()) dlListState.animateScrollToItem(st.dlLog.size - 1)
            }
            Card(Modifier.weight(1f).fillMaxHeight(), colors = CardDefaults.cardColors(containerColor = CardGlassBackground), shape = RoundedCornerShape(15.dp)) {
                Column(Modifier.padding(8.dp)) {
                    Text("سجل التحميل", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = Color.White, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                    HorizontalDivider(color = Color(0x1FFFFFFF), modifier = Modifier.padding(vertical = 4.dp))
                    LazyColumn(state = dlListState, modifier = Modifier.weight(1f)) {
                        items(st.dlLog) { e ->
                            Text("${if (e.success) "✓" else "✕"} ${e.label}", fontSize = 11.sp, color = if (e.success) SuccessGreen else ErrorPink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    HorizontalDivider(color = Color(0x1FFFFFFF), modifier = Modifier.padding(vertical = 4.dp))
                    Text("نجح ${st.dlOk} · فشل ${st.dlFail}", fontSize = 11.sp, color = Color.LightGray, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                }
            }

            val cvListState = rememberLazyListState()
            LaunchedEffect(st.cvLog.size) {
                if (st.cvLog.isNotEmpty()) cvListState.animateScrollToItem(st.cvLog.size - 1)
            }
            Card(Modifier.weight(1f).fillMaxHeight(), colors = CardDefaults.cardColors(containerColor = CardGlassBackground), shape = RoundedCornerShape(15.dp)) {
                Column(Modifier.padding(8.dp)) {
                    Text("سجل التحويل", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = Color.White, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                    HorizontalDivider(color = Color(0x1FFFFFFF), modifier = Modifier.padding(vertical = 4.dp))
                    LazyColumn(state = cvListState, modifier = Modifier.weight(1f)) {
                        items(st.cvLog) { e ->
                            Text("${if (e.success) "✓" else "✕"} ${e.label}", fontSize = 11.sp, color = if (e.success) SuccessGreen else ErrorPink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    HorizontalDivider(color = Color(0x1FFFFFFF), modifier = Modifier.padding(vertical = 4.dp))
                    Text("نجح ${st.cvOk} · فشل ${st.cvFail}", fontSize = 11.sp, color = Color.LightGray, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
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
    var viewedList by remember { mutableStateOf(SettingsManager.getViewedFolders(context)) }
    val listState = rememberLazyListState()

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
        listState.scrollToItem(0)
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
                .fillMaxHeight(0.82f)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
            colors = CardDefaults.cardColors(containerColor = Color(0xF510141C)),
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.5.dp, Color(0xFF00D4B4))
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    FilterChip(cur.absolutePath == root.absolutePath, { cur = root }, { Text("📱 ذاكرة الهاتف", fontSize = 11.sp) })
                    FilterChip(cur.name == "Download", { File(root, "Download").takeIf { it.exists() }?.let { cur = it } }, { Text("⬇ Download", fontSize = 11.sp) })

                    viewedList.take(6).forEach { vf ->
                        FilterChip(
                            selected = cur.absolutePath == vf.path,
                            onClick = {
                                if (!vf.isUri) {
                                    val f = File(vf.path)
                                    if (f.exists()) cur = f else onToast("المجلد غير متوفر")
                                } else {
                                    onFolderChosen(vf.path, true)
                                }
                            },
                            label = { Text("📁 ${vf.name}", fontSize = 11.sp, maxLines = 1) }
                        )
                    }

                    FilterChip(false, { safPicker.launch(null) }, { Text("📂 متصفح النظام", fontSize = 11.sp, color = GoldStarColor) })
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

                LazyColumn(state = listState, modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                            BrowserMode.PICK_CONVERT_JSON_FOLDER -> "حفظ ملفات WebP في هذا المجلد"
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
    itemsState: MutableState<List<StickerFileItem>>,
    gridState: LazyGridState,
    listState: LazyListState,
    targetScrollIndex: Int = -1,
    onTargetScrolled: () -> Unit = {},
    clearSelectionTick: Int = 0,
    onSelectionModeChanged: (Boolean) -> Unit = {},
    isAppInForeground: Boolean = true,
    onToast: (String) -> Unit,
    onOpenSticker: (List<StickerFileItem>, Int) -> Unit,
    onRequestFolderPicker: (BrowserMode, List<StickerFileItem>) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var rawItems by itemsState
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

    // إبلاغ التطبيق عما إذا كان وضع التحديد نشطاً
    LaunchedEffect(selected.isNotEmpty()) {
        onSelectionModeChanged(selected.isNotEmpty())
    }
    DisposableEffect(Unit) {
        onDispose { onSelectionModeChanged(false) }
    }

    // تفريغ التحديد عند الضغط على زر الرجوع في التطبيق
    LaunchedEffect(clearSelectionTick) {
        if (clearSelectionTick > 0) {
            selected = emptySet()
        }
    }

    // اعتراض زر الرجوع الخاص بالنظام أو السحب (Gesture Navigation)
    BackHandler(enabled = selected.isNotEmpty()) {
        selected = emptySet()
    }
    val currentSelected by rememberUpdatedState(selected)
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

    LaunchedEffect(targetScrollIndex, filtered.size) {
        if (targetScrollIndex in filtered.indices) {
            if (viewMode == "grid") {
                gridState.scrollToItem(targetScrollIndex)
            } else {
                listState.scrollToItem(targetScrollIndex)
            }
            onTargetScrolled()
        }
    }

    fun closeOverlays() { sortMenuOpen = false; if (searchOpen) { searchOpen = false; searchQuery = "" } }

    var visibleStickerIndices by remember { mutableStateOf<List<Int>>(emptyList()) }
    var showFolderPositionIndicator by remember { mutableStateOf(false) }

    LaunchedEffect(viewMode, gridState, listState) {
        snapshotFlow {
            if (viewMode == "grid") gridState.isScrollInProgress else listState.isScrollInProgress
        }.collectLatest { scrolling ->
            if (scrolling) {
                showFolderPositionIndicator = true
            } else {
                delay(700)
                showFolderPositionIndicator = false
            }
        }
    }

    LaunchedEffect(viewMode, gridState, listState) {
        snapshotFlow {
            if (viewMode == "grid") {
                gridState.layoutInfo.visibleItemsInfo.map { it.index }
            } else {
                listState.layoutInfo.visibleItemsInfo.map { it.index }
            }
        }.collect { visibleStickerIndices = it }
    }

    // اكتشاف التمرير السريع: يتجمد الأنيميشن تلقائياً أثناء السحب السريع
    val isScrolling by remember {
        derivedStateOf {
            if (viewMode == "grid") gridState.isScrollInProgress else listState.isScrollInProgress
        }
    }

    // حصر الملصقات المتحركة بـ 20 ملصقاً فقط كحد أقصى للأقرب للشاشة
    val activeRange by remember(viewMode, filtered, visibleStickerIndices) {
        derivedStateOf {
            if (filtered.isEmpty()) {
                IntRange.EMPTY
            } else if (visibleStickerIndices.isEmpty()) {
                0..(filtered.size.coerceAtMost(20) - 1)
            } else {
                val first = visibleStickerIndices.minOrNull() ?: 0
                val last = visibleStickerIndices.maxOrNull() ?: first
                val visibleCount = (last - first + 1).coerceAtMost(20)
                val padding = ((20 - visibleCount) / 2).coerceAtLeast(0)
                val start = (first - padding).coerceAtLeast(0)
                val end = (start + 19).coerceAtMost(filtered.lastIndex)
                start..end
            }
        }
    }

    Column(Modifier.fillMaxSize().padding(top = 74.dp, start = 10.dp, end = 10.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .clip(RoundedCornerShape(14.dp))
                .background(DarkGlassBackground)
                .border(1.dp, Color(0x30FFE096), RoundedCornerShape(14.dp))
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            AnimatedVisibility(
                visible = selected.isNotEmpty(),
                enter = fadeIn() + expandHorizontally(),
                exit = fadeOut() + shrinkHorizontally()
            ) {
                IconButton(
                    onClick = { selected = emptySet() },
                    modifier = Modifier.size(42.dp).clip(RoundedCornerShape(11.dp)).background(TealGradient)
                ) {
                    Icon(Icons.Default.Close, null, tint = Color.White, modifier = Modifier.size(19.dp))
                }
            }

            Text("${filtered.size} JSON", color = Color(0xFF9FF7E8), fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 2.dp))

            Box(
                Modifier.size(42.dp).clip(RoundedCornerShape(11.dp)).background(TealGradient).pointerInput(viewMode) {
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
            ) { Icon(if (viewMode == "grid") Icons.Default.ViewList else Icons.Default.GridView, null, tint = Color.White, modifier = Modifier.size(19.dp)) }

            IconButton({ sortMenuOpen = false; searchOpen = !searchOpen; if (!searchOpen) searchQuery = "" }, Modifier.size(42.dp).clip(RoundedCornerShape(11.dp)).background(TealGradient)) {
                Icon(Icons.Default.Search, null, tint = Color.White, modifier = Modifier.size(19.dp))
            }

            IconButton(
                onClick = {
                    closeOverlays()
                    if (currentSelected.isNotEmpty()) {
                        val items = filtered.filter { currentSelected.contains(it.path) }
                        val added = FavoritesManager.addStickersToFavorites(context, items)
                        favNames = FavoritesManager.getFavoriteStickerNames(context); selected = emptySet()
                        onToast(if (added > 0) "تم اضافة العناصر للمفضلة" else "موجودة في المفضلة سابقاً")
                    } else if (!isFavoritesMode) {
                        folderFav = FavoritesManager.toggleFolderFavorite(context, folderPath)
                        onToast(if (folderFav) "تم اضافة المجلد للمفضلة" else "تمت إزالة المجلد من المفضلة")
                    }
                },
                modifier = Modifier.size(42.dp).clip(RoundedCornerShape(11.dp)).background(TealGradient)
            ) { Icon(Icons.Default.Star, null, tint = if (currentSelected.isEmpty() && folderFav) GoldStarColor else Color.White, modifier = Modifier.size(19.dp)) }

            Box {
                IconButton({ if (searchOpen) { searchOpen = false; searchQuery = "" }; sortMenuOpen = !sortMenuOpen }, Modifier.size(42.dp).clip(RoundedCornerShape(11.dp)).background(TealGradient)) {
                    Icon(Icons.Default.SwapVert, null, tint = Color.White, modifier = Modifier.size(19.dp))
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

        AnimatedVisibility(selected.isNotEmpty()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xEE0C222A))
                    .border(1.dp, Color(0xFF00D4B4), RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("${selected.size}/${filtered.size}", color = Color(0xFF9FF7E8), fontWeight = FontWeight.Bold, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 2.dp))
                IconButton({ selected = if (filtered.all { selected.contains(it.path) }) emptySet() else filtered.map { it.path }.toSet() }, Modifier.size(42.dp).clip(RoundedCornerShape(11.dp)).background(TealGradient)) { Icon(Icons.Default.SelectAll, null, tint = Color.White, modifier = Modifier.size(19.dp)) }
                IconButton({ FileOperations.shareItems(context, filtered.filter { selected.contains(it.path) }) }, Modifier.size(42.dp).clip(RoundedCornerShape(11.dp)).background(TealGradient)) { Icon(Icons.Default.Share, null, tint = Color.White, modifier = Modifier.size(19.dp)) }
                IconButton({
                    val idxs = filtered.mapIndexedNotNull { i, it -> if (selected.contains(it.path)) i else null }
                    if (idxs.size >= 2) { selected = (idxs.min()..idxs.max()).map { filtered[it].path }.toSet() } else onToast("حدد ملصقين أولاً")
                }, Modifier.size(42.dp).clip(RoundedCornerShape(11.dp)).background(TealGradient)) { Icon(Icons.Default.SwapHoriz, null, tint = Color.White, modifier = Modifier.size(19.dp)) }
                IconButton({ onRequestFolderPicker(BrowserMode.PICK_DEST_MOVE, filtered.filter { selected.contains(it.path) }); selected = emptySet() }, Modifier.size(42.dp).clip(RoundedCornerShape(11.dp)).background(TealGradient)) { Icon(Icons.Default.DriveFileMove, null, tint = Color.White, modifier = Modifier.size(19.dp)) }
                IconButton({ onRequestFolderPicker(BrowserMode.PICK_DEST_COPY, filtered.filter { selected.contains(it.path) }); selected = emptySet() }, Modifier.size(42.dp).clip(RoundedCornerShape(11.dp)).background(TealGradient)) { Icon(Icons.Default.ContentCopy, null, tint = Color.White, modifier = Modifier.size(19.dp)) }
                IconButton({ delConfirm = true }, Modifier.size(42.dp).clip(RoundedCornerShape(11.dp)).background(TealGradient)) { Icon(Icons.Default.Delete, null, tint = Color.White, modifier = Modifier.size(19.dp)) }
            }
        }

        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val availableHeight = maxHeight
            Box(Modifier.fillMaxSize()) {
            val cellH = if (viewMode == "grid") ((availableHeight - 6.dp * (rows - 1)) / rows).coerceAtLeast(70.dp)
            else ((availableHeight - 6.dp * (listCount - 1)) / listCount).coerceAtLeast(52.dp)

            if (viewMode == "grid") {
                LazyVerticalGrid(GridCells.Fixed(cols), modifier = Modifier.fillMaxSize(), state = gridState, verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(filtered, key = { _, it -> it.path }) { idx, item ->
                        val isSel = selected.contains(item.path)
                        Card(
                            Modifier.height(cellH).pointerInput(item.path) {
                                detectTapGestures(
                                    onLongPress = {
                                        closeOverlays()
                                        selected = currentSelected + item.path
                                    },
                                    onTap = {
                                        closeOverlays()
                                        if (currentSelected.isNotEmpty()) {
                                            selected = if (currentSelected.contains(item.path)) {
                                                currentSelected - item.path
                                            } else {
                                                currentSelected + item.path
                                            }
                                        } else {
                                            onOpenSticker(filtered, idx)
                                        }
                                    }
                                )
                            },
                            border = if (isSel) BorderStroke(2.dp, Color(0xFF00E5C3)) else BorderStroke(1.dp, Color(0x28FFE096)),
                            colors = CardDefaults.cardColors(containerColor = CardGlassBackground)
                        ) {
                            Column(Modifier.fillMaxSize()) {
                                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    StickerThumbnail(
                        item = item,
                        isActive = idx in activeRange,
                        isScrolling = isScrolling,
                        isAppInForeground = isAppInForeground
                    )
                                    if (isSel) Icon(Icons.Default.CheckCircle, null, tint = Color(0xFF00E5C3), modifier = Modifier.align(Alignment.TopStart).padding(3.dp).size(18.dp))
                                    if (favNames.contains(item.name)) Text("★", color = GoldStarColor, fontSize = 13.sp, modifier = Modifier.align(Alignment.TopEnd).padding(3.dp))
                                }
                                Text(item.name, color = Color.White, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp))
                            }
                        }
                    }
                }
            } else {
                LazyColumn(Modifier.fillMaxSize(), state = listState, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(filtered, key = { _, it -> it.path }) { idx, item ->
                        val isSel = selected.contains(item.path)
                        Card(
                            Modifier.fillMaxWidth().height(cellH).pointerInput(item.path) {
                                detectTapGestures(
                                    onLongPress = {
                                        closeOverlays()
                                        selected = currentSelected + item.path
                                    },
                                    onTap = {
                                        closeOverlays()
                                        if (currentSelected.isNotEmpty()) {
                                            selected = if (currentSelected.contains(item.path)) {
                                                currentSelected - item.path
                                            } else {
                                                currentSelected + item.path
                                            }
                                        } else {
                                            onOpenSticker(filtered, idx)
                                        }
                                    }
                                )
                            },
                            border = if (isSel) BorderStroke(2.dp, Color(0xFF00E5C3)) else null,
                            colors = CardDefaults.cardColors(containerColor = CardGlassBackground)
                        ) {
                            Row(Modifier.fillMaxSize().padding(6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Box(Modifier.fillMaxHeight().aspectRatio(1f), contentAlignment = Alignment.Center) { StickerThumbnail(
                        item = item,
                        isActive = idx in activeRange,
                        isScrolling = isScrolling,
                        isAppInForeground = isAppInForeground
                    ) }
                                Text(item.name, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                if (favNames.contains(item.name)) Text("★", color = GoldStarColor, fontSize = 16.sp)
                            }
                        }
                    }
                }
            }

                if (showFolderPositionIndicator && filtered.size > 1) {
                    val scrollProgress = if (viewMode == "grid") {
                        val info = gridState.layoutInfo
                        val itemHeight = (info.visibleItemsInfo.firstOrNull()?.size?.height ?: 1).coerceAtLeast(1)
                        val maxIndex = (filtered.size - info.visibleItemsInfo.size).coerceAtLeast(1)
                        ((gridState.firstVisibleItemIndex + gridState.firstVisibleItemScrollOffset.toFloat() / itemHeight) / maxIndex).coerceIn(0f, 1f)
                    } else {
                        val info = listState.layoutInfo
                        val itemHeight = (info.visibleItemsInfo.firstOrNull()?.size ?: 1).coerceAtLeast(1)
                        val maxIndex = (filtered.size - info.visibleItemsInfo.size).coerceAtLeast(1)
                        ((listState.firstVisibleItemIndex + listState.firstVisibleItemScrollOffset.toFloat() / itemHeight) / maxIndex).coerceIn(0f, 1f)
                    }
                    val indicatorHeight = 34.dp
                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(end = 1.dp)
                            .offset(y = (availableHeight - indicatorHeight).coerceAtLeast(0.dp) * scrollProgress)
                            .width(3.dp)
                            .height(indicatorHeight)
                            .clip(CircleShape)
                            .background(Color(0xFFFFD54F))
                    )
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
private fun StickerThumbnail(
    item: StickerFileItem,
    isActive: Boolean,
    isScrolling: Boolean = false,
    isAppInForeground: Boolean = true
) {
    val context = LocalContext.current
    var jsonStr by remember(item.path) { mutableStateOf<String?>(null) }
    LaunchedEffect(item.path) {
        if (item.isUri) jsonStr = FileOperations.readText(context, item)
    }

    // تفعيل الكاش في الذاكرة حتى لا يعاد فك تشفير JSON إطلاقاً
    val comp by rememberLottieComposition(
        spec = if (!item.isUri) LottieCompositionSpec.File(item.path)
               else LottieCompositionSpec.JsonString(jsonStr ?: "{}"),
        cacheKey = item.path
    )

    // الحركة تعمل فقط: إذا كان الملصق ضمن الـ 20، والتمرير متوقف، والتطبيق مفتوح في الواجهة
    val shouldPlay = isActive && !isScrolling && isAppInForeground

    if (comp != null) {
        LottieAnimation(
            composition = comp,
            iterations = LottieConstants.IterateForever,
            isPlaying = shouldPlay,
            modifier = Modifier.fillMaxSize(0.92f)
        )
    } else {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Color(0xFF00D4B4))
        }
    }
}
@Composable
fun SingleViewerScreen(
    items: List<StickerFileItem>,
    startIndex: Int,
    onToast: (String) -> Unit,
    onTitleChanged: (String) -> Unit,
    onPageChanged: (Int) -> Unit = {},
    onItemsChanged: (List<StickerFileItem>) -> Unit,
    onRequestFolderPicker: (BrowserMode, List<StickerFileItem>) -> Unit,
    onOpenEditor: (StickerFileItem, String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    if (items.isEmpty()) return
    val pager = rememberPagerState(initialPage = startIndex.coerceIn(0, items.lastIndex)) { items.size }

    LaunchedEffect(pager.currentPage) {
        onPageChanged(pager.currentPage)
    }

    val cur = items.getOrNull(pager.currentPage) ?: items.first()
    LaunchedEffect(cur.path) { onTitleChanged(cur.name) }
    var fav by remember(cur.path) { mutableStateOf(FavoritesManager.isStickerFavorite(context, cur.name)) }
    var delDlg by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            // [التعديل 1]: رفعنا المسافة السفلية إلى 96dp ليرتفع الشريط فوق زر الرجوع العائم تماماً
            .padding(top = 76.dp, start = 14.dp, end = 14.dp, bottom = 96.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // مسافة مرنة في الأعلى لوزن الشاشة
        Spacer(Modifier.weight(1f))

        // [التعديل 2]: مربع عرض الملصق أصبح مربعاً متناسقاً (نسبة 1:1) وعرض 86% بدلاً من أخذ الشاشة طولياً
        Card(
            modifier = Modifier
                .fillMaxWidth(0.86f)
                .aspectRatio(1f),
            colors = CardDefaults.cardColors(containerColor = Color(0x700A0E14)),
            shape = RoundedCornerShape(22.dp),
            border = BorderStroke(1.dp, Color(0x33FFE096))
        ) {
            Box(Modifier.fillMaxSize()) {
                HorizontalPager(pager, modifier = Modifier.fillMaxSize()) { page ->
                    val it = items[page]
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        var j by remember(it.path) { mutableStateOf<String?>(null) }
                        LaunchedEffect(it.path) { if (it.isUri) j = FileOperations.readText(context, it) }
                        val c by rememberLottieComposition(
                            if (!it.isUri) LottieCompositionSpec.File(it.path)
                            else LottieCompositionSpec.JsonString(j ?: "{}")
                        )
                        LottieAnimation(
                            c,
                            iterations = LottieConstants.IterateForever,
                            modifier = Modifier.fillMaxSize(0.85f)
                        )
                    }
                }
                if (fav) Text("★", color = GoldStarColor, fontSize = 24.sp, modifier = Modifier.align(Alignment.TopEnd).padding(14.dp))
            }
        }

        // مسافة مرنة في الأسفل
        Spacer(Modifier.weight(1f))

        // شريط الأدوات السفلي
        Row(
            modifier = Modifier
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
    var convertF by remember(reloadTick) { mutableStateOf(SettingsManager.getFolderDisplayName(SettingsManager.getFolderPath(context, "folder_convert", ""))) }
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
        SettingRowCard("مجلد حفظ التحويل", Icons.Default.Autorenew, convertF) { onPickFolderRequest("folder_convert") }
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
fun UseStickersScreen(onSelectWhatsApp: () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(top = 78.dp, start = 14.dp, end = 14.dp, bottom = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // نص رأس الشاشة
        Card(
            Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = CardGlassBackground),
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, Color(0x3300D4B4))
        ) {
            Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    "استخدم الملصقات في أحد تطبيقات التواصل",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.5.sp,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "اختر التطبيق الذي تود تصدير الحزم إليه مباشرة",
                    color = Color(0xFF9FF7E8),
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center
                )
            }
        }

        // بطاقة واتساب
        Card(
            Modifier
                .fillMaxWidth()
                .clickable { onSelectWhatsApp() },
            colors = CardDefaults.cardColors(containerColor = CardGlassBackground),
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.5.dp, Color(0xFF25D366))
        ) {
            Row(
                Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    Modifier
                        .size(50.dp)
                        .clip(RoundedCornerShape(15.dp))
                        .background(Color(0xFF25D366)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Chat, null, tint = Color.White, modifier = Modifier.size(28.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text("واتساب (WhatsApp)", color = Color.White, fontSize = 16.5.sp, fontWeight = FontWeight.ExtraBold)
                    Text("إضافة حزم ملصقات WebP المتحركة فوراً", color = Color(0xFF86EFAC), fontSize = 12.sp)
                }
                Icon(Icons.Default.ChevronLeft, null, tint = Color(0xFF25D366))
            }
        }
    }
}

// دالة الفحص الذكي التلقائي لشروط واتساب
// دالة الفحص الذكي التلقائي لشروط واتساب
fun validateStickerForWhatsApp(file: File): Boolean {
    if (!file.exists() || !file.isFile) return false
    if (file.length() <= 0 || file.length() > 495 * 1024) return false

    try {
        val header = ByteArray(12)
        file.inputStream().use { it.read(header) }
        val isRiff = header[0] == 'R'.code.toByte() && header[1] == 'I'.code.toByte() && header[2] == 'F'.code.toByte() && header[3] == 'F'.code.toByte()
        val isWebp = header[8] == 'W'.code.toByte() && header[9] == 'E'.code.toByte() && header[10] == 'B'.code.toByte() && header[11] == 'P'.code.toByte()
        if (!isRiff || !isWebp) return false
    } catch (_: Exception) { return false }

    try {
        val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(file.absolutePath, options)
        if (options.outWidth != 512 || options.outHeight != 512) return false
    } catch (_: Exception) { return false }

    return true
}

// عارض الملصقات المتحركة الأصلي بدقة 100%
@Composable
fun AnimatedWebpView(file: File, modifier: Modifier = Modifier) {
    androidx.compose.ui.viewinterop.AndroidView(
        modifier = modifier,
        factory = { ctx ->
            android.widget.ImageView(ctx).apply {
                scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            }
        },
        update = { imageView ->
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                try {
                    val source = android.graphics.ImageDecoder.createSource(file)
                    val drawable = android.graphics.ImageDecoder.decodeDrawable(source)
                    imageView.setImageDrawable(drawable)
                    if (drawable is android.graphics.drawable.AnimatedImageDrawable) {
                        drawable.repeatCount = android.graphics.drawable.AnimatedImageDrawable.REPEAT_INFINITE
                        drawable.start()
                    }
                } catch (_: Exception) {
                    imageView.setImageBitmap(android.graphics.BitmapFactory.decodeFile(file.absolutePath))
                }
            } else {
                imageView.setImageBitmap(android.graphics.BitmapFactory.decodeFile(file.absolutePath))
            }
        }
    )
}

@Composable
fun WhatsAppPacksScreen(
    importFolderPath: String,
    importTick: Int,
    viewedPackId: String?,
    onViewedPackChange: (String?) -> Unit,
    onPickNewFolder: () -> Unit,
    onToast: (String) -> Unit,
    onInstallPack: (WhatsAppStickerPack) -> Unit
) {
    val context = LocalContext.current
    var packs by remember { mutableStateOf<List<WhatsAppStickerPack>>(emptyList()) }
    var editingPack by remember { mutableStateOf<WhatsAppStickerPack?>(null) }
    var editNameInput by remember { mutableStateOf("") }
    var deletePackConfirm by remember { mutableStateOf<WhatsAppStickerPack?>(null) }


    // الحزمة المفتوحة حالياً للتفاصيل
    val currentViewedPack = packs.find { it.identifier == viewedPackId }

    // لاقط إضافة ملصقات جديدة للحزمة من ملفات الهاتف
    val addStickerPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        currentViewedPack?.let { p ->
            if (uris.isEmpty()) return@rememberLauncherForActivityResult
            var addedCount = 0
            val updatedList = p.stickerFiles.toMutableList()

            for (uri in uris) {
                if (updatedList.size >= 30) {
                    onToast("تم الوصول للحد الأقصى (30 ملصقاً)")
                    break
                }
                try {
                    val temp = File(context.cacheDir, "added_${System.currentTimeMillis()}_${addedCount}.webp")
                    context.contentResolver.openInputStream(uri)?.use { inp ->
                        temp.outputStream().use { out -> inp.copyTo(out) }
                    }
                    if (validateStickerForWhatsApp(temp)) {
                        updatedList.add(temp)
                        addedCount++
                    } else {
                        temp.delete()
                    }
                } catch (_: Exception) {}
            }

            if (addedCount > 0) {
                p.stickerFiles = updatedList
                packs = packs.toList()
                onToast("تمت إضافة $addedCount ملصقات للحزمة ✓")
            } else {
                onToast("الملصقات المختارة غير متوافقة مع شروط واتساب (512x512 أو >495KB)")
            }
        }
    }

    // تحميل الحزم المحفوظة عند فتح الشاشة
    LaunchedEffect(Unit) {
        packs = WhatsAppStickerBridge.ensureLoaded(context)
    }

    // استيراد مجلد جديد عند اختيار المستخدم له
    LaunchedEffect(importTick) {
        if (importTick <= 0 || importFolderPath.isBlank()) return@LaunchedEffect

        val dir = File(importFolderPath)
        val allFiles = dir.listFiles { f ->
            f.isFile && f.extension.equals("webp", ignoreCase = true)
        }?.toList() ?: emptyList()
        val validWebpFiles = allFiles.filter { validateStickerForWhatsApp(it) }.sortedBy { it.name }

        if (validWebpFiles.size < 3) {
            onToast("لا توجد ملصقات كافية صالحة لواتساب (المطلوب 3 على الأقل)")
        } else {
            val baseName = dir.name.ifBlank { "حزمة" }
            val chunks = validWebpFiles.chunked(30).toMutableList()
            if (chunks.size > 1 && chunks.last().size < 3) {
                val lastFew = chunks.removeAt(chunks.lastIndex)
                val previous = chunks.removeAt(chunks.lastIndex).toMutableList()
                val combined = previous + lastFew
                chunks.add(combined.take(30))
                if (combined.size > 30) chunks.add(combined.drop(30))
            }

            val newPacks = chunks.mapIndexed { idx, files ->
                val id = "${dir.name}_pack_${idx + 1}".replace(Regex("[^A-Za-z0-9_]"), "_")
                WhatsAppStickerPack(
                    identifier = id,
                    name = "$baseName ${idx + 1}",
                    trayIconFileName = "${id}_tray.png",
                    stickerFiles = files,
                    isAnimated = true
                )
            }
            WhatsAppStickerBridge.registerAndSavePacks(context, newPacks)
            packs = WhatsAppStickerBridge.ensureLoaded(context)
            onToast("تم استيراد ${newPacks.size} حزمة وحفظها")
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(top = 78.dp, start = 14.dp, end = 14.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // ==========================================
        // 1. شاشة تفاصيل الحزمة وعرض ملصقاتها المتحركة
        // ==========================================
        if (currentViewedPack != null) {
            // شريط العنوان العلوي للحزمة مع زر الرجوع لقائمة الحزم
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = CardGlassBackground),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, Color(0x3300D4B4))
            ) {
                Row(
                    Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    IconButton(
                        onClick = { onViewedPackChange(null) },
                        modifier = Modifier.size(36.dp).clip(CircleShape).background(Color(0x3300D4B4))
                    ) {
                        Icon(Icons.Default.ArrowForward, "رجوع", tint = Color.White)
                    }

                    Column(Modifier.weight(1f)) {
                        Text(currentViewedPack.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text("${currentViewedPack.stickerFiles.size} من 30 ملصقاً", color = Color(0xFF5EEAD4), fontSize = 11.5.sp)
                    }

                    Button(
                        onClick = { onInstallPack(currentViewedPack) },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF25D366)),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Default.Add, null, tint = Color.White, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("إضافة لواتساب", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            // شبكة عرض ملصقات الحزمة (متحركة) مع إمكانية الحذف والإضافة
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // زر إضافة ملصق جديد للحزمة (يظهر كبطاقة أولى)
                if (currentViewedPack.stickerFiles.size < 30) {
                    item {
                        Card(
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f)
                                .clickable { addStickerPicker.launch("image/webp") },
                            colors = CardDefaults.cardColors(containerColor = Color(0x2200D4B4)),
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.2.dp, Color(0x6600D4B4))
                        ) {
                            Column(
                                Modifier.fillMaxSize(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Icon(Icons.Default.Add, null, tint = Color(0xFF5EEAD4), modifier = Modifier.size(28.dp))
                                Spacer(Modifier.height(4.dp))
                                Text("إضافة ملصق", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                // عرض الملصقات الحالية (متحركة)
                itemsIndexed(currentViewedPack.stickerFiles) { idx, file ->
                    Card(
                        Modifier.fillMaxWidth().aspectRatio(1f),
                        colors = CardDefaults.cardColors(containerColor = CardGlassBackground),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, Color(0x22FFFFFF))
                    ) {
                        Box(Modifier.fillMaxSize()) {
                            // عرض الملصق متحركاً بحركته الكاملة
                            AnimatedWebpView(file = file, modifier = Modifier.fillMaxSize().padding(6.dp))

                            // زر حذف الملصق الفردي من الحزمة (✕)
                            IconButton(
                                onClick = {
                                    if (currentViewedPack.stickerFiles.size <= 3) {
                                        onToast("واتساب يشترط 3 ملصقات على الأقل في الحزمة")
                                    } else {
                                        currentViewedPack.stickerFiles = currentViewedPack.stickerFiles.filterIndexed { i, _ -> i != idx }
                                        packs = packs.toList()
                                        WhatsAppStickerBridge.savePacks(context)
                                        onToast("تم حذف الملصق من الحزمة")
                                    }
                                },
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(4.dp)
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xDDEF4444))
                            ) {
                                Icon(Icons.Default.Close, "حذف", tint = Color.White, modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                }
            }

        } else {
            Button(
                onClick = onPickNewFolder,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00C4A7)),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Default.Add, null, tint = Color.White)
                Spacer(Modifier.width(6.dp))
                Text("+ استيراد حزمة من مجلد", color = Color.White, fontWeight = FontWeight.Bold)
            }
            // ==========================================
            // 2. قائمة الحزم المقسمة الرئيسية
            // ==========================================
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = CardGlassBackground),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, Color(0x3300D4B4))
            ) {
                Row(
                    Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text("📁 الحزم المحفوظة", color = Color(0xFF00D4B4), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text("اضغط على أي حزمة لاستعراض ملصقاتها", color = Color.LightGray, fontSize = 11.5.sp)
                    }
                    Text("${packs.size} حزم", color = Color(0xFF86EFAC), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(packs) { pack ->
                    Card(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onViewedPackChange(pack.identifier) }, // فتح عناصر الحزمة عند الضغط
                        colors = CardDefaults.cardColors(containerColor = CardGlassBackground),
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(1.dp, Color(0x22FFFFFF))
                    ) {
                        Row(
                            Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                Modifier
                                    .size(46.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0x2200D4B4))
                                    .border(1.dp, Color(0x6600D4B4), RoundedCornerShape(12.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("✨", fontSize = 20.sp)
                            }

                            Column(Modifier.weight(1f)) {
                                Text(pack.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text("${pack.stickerFiles.size} ملصقاً (اضغط للعرض)", color = Color(0xFF5EEAD4), fontSize = 11.5.sp)
                            }

                            // 1. رمز القلم ✏️ لتعديل اسم الحزمة
                            IconButton(
                                onClick = {
                                    editingPack = pack
                                    editNameInput = pack.name
                                },
                                modifier = Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(Color(0x22FFFFFF))
                            ) {
                                Icon(Icons.Default.Edit, "تعديل", tint = Color.White, modifier = Modifier.size(17.dp))
                            }

                            // 2. زر حذف الحزمة بالكامل 🗑️
                            IconButton(
                                onClick = { deletePackConfirm = pack },
                                modifier = Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(Color(0x22EF4444))
                            ) {
                                Icon(Icons.Default.Delete, "حذف الحزمة", tint = Color(0xFFFF8293), modifier = Modifier.size(17.dp))
                            }

                            // 3. زر الإضافة السريعة لواتساب ➕
                            IconButton(
                                onClick = { onInstallPack(pack) },
                                modifier = Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF25D366))
                            ) {
                                Icon(Icons.Default.Add, "إضافة لواتساب", tint = Color.White, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    // نافذة تأكيد حذف الحزمة 🗑️
    deletePackConfirm?.let { packToDelete ->
        AlertDialog(
            onDismissRequest = { deletePackConfirm = null },
            title = { Text("حذف الحزمة") },
            text = { Text("هل تريد إزالة حزمة [${packToDelete.name}] من القائمة؟") },
            confirmButton = {
                Button(
                    onClick = {
                        WhatsAppStickerBridge.removePack(packToDelete.identifier)
                        packs = packs.filterNot { it.identifier == packToDelete.identifier }
                        deletePackConfirm = null
                        onToast("تم حذف الحزمة من القائمة")
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444))
                ) { Text("حذف") }
            },
            dismissButton = {
                OutlinedButton(onClick = { deletePackConfirm = null }) { Text("إلغاء") }
            },
            containerColor = Color(0xFF161A22)
        )
    }

    // نافذة تعديل اسم الحزمة ✏️
    editingPack?.let { ep ->
        AlertDialog(
            onDismissRequest = { editingPack = null },
            title = { Text("تعديل اسم الحزمة ✏️", fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = editNameInput,
                    onValueChange = { editNameInput = it },
                    singleLine = true,
                    label = { Text("اسم الحزمة في واتساب") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val n = editNameInput.trim()
                        if (n.isNotEmpty()) {
                            ep.name = n
                            packs = packs.toList()
                            WhatsAppStickerBridge.savePacks(context)
                            onToast("تم تغيير اسم الحزمة")
                        }
                        editingPack = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00C4A7))
                ) { Text("حفظ") }
            },
            dismissButton = {
                OutlinedButton(onClick = { editingPack = null }) { Text("إلغاء") }
            },
            containerColor = Color(0xFF161A22)
        )
    }
}
