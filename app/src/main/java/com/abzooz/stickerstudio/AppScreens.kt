package com.abzooz.stickerstudio

import android.content.Intent
import android.os.Build
import android.os.Environment
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airbnb.lottie.compose.*
import java.io.File

enum class ScreenType {
    HOME, TELEGRAM_DOWNLOAD, GALLERY, FILE_BROWSER, FOLDER_GRID, SINGLE_VIEWER, SETTINGS
}

@Composable
fun AppNavigation(
    openedStickerPath: String? = null,
    onFinishApp: () -> Unit
) {
    val navStack = remember { mutableStateListOf(ScreenType.HOME) }
    var currentFolder by remember { mutableStateOf<String?>(null) }
    var currentStickerPath by remember { mutableStateOf(openedStickerPath) }

    var exitConfirmDialog by remember { mutableStateOf(false) }
    var runningExitDialog by remember { mutableStateOf(false) }

    val dlState by TelegramDownloadService.progressState.collectAsState()

    LaunchedEffect(openedStickerPath) {
        if (!openedStickerPath.isNullOrBlank()) {
            currentStickerPath = openedStickerPath
            if (navStack.lastOrNull() != ScreenType.SINGLE_VIEWER) {
                navStack.add(ScreenType.SINGLE_VIEWER)
            }
        }
    }

    val currentScreen = navStack.last()

    val handleBack: () -> Unit = {
        if (dlState.isRunning && currentScreen == ScreenType.TELEGRAM_DOWNLOAD) {
            runningExitDialog = true
        } else if (navStack.size > 1) {
            navStack.removeAt(navStack.size - 1)
        } else {
            exitConfirmDialog = true
        }
    }

    BackHandler(enabled = true) {
        handleBack()
    }

    SmokeBackground {
        Box(modifier = Modifier.fillMaxSize()) {
            when (currentScreen) {
                ScreenType.HOME -> HomeScreen(
                    onDownloadClick = { navStack.add(ScreenType.TELEGRAM_DOWNLOAD) },
                    onConvertClick = { /* منتقي ملف TGS */ },
                    onGalleryClick = { navStack.add(ScreenType.GALLERY) }
                )
                ScreenType.TELEGRAM_DOWNLOAD -> TelegramDownloadScreen()
                ScreenType.GALLERY -> GalleryScreen(
                    onOpenFolder = { navStack.add(ScreenType.FILE_BROWSER) },
                    onOpenFavorites = {
                        currentFolder = "Favorites"
                        navStack.add(ScreenType.FOLDER_GRID)
                    }
                )
                ScreenType.FILE_BROWSER -> InternalFileBrowserScreen(
                    onFolderSelected = { folder ->
                        currentFolder = folder.absolutePath
                        navStack.add(ScreenType.FOLDER_GRID)
                    }
                )
                ScreenType.FOLDER_GRID -> FolderGridScreen(
                    folderPath = currentFolder ?: "",
                    onStickerClick = { path ->
                        currentStickerPath = path
                        navStack.add(ScreenType.SINGLE_VIEWER)
                    }
                )
                ScreenType.SINGLE_VIEWER -> SingleViewerScreen(
                    stickerPath = currentStickerPath ?: "",
                    onBack = { handleBack() }
                )
                ScreenType.SETTINGS -> SettingsScreen()
            }

            IconButton(
                onClick = handleBack,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 16.dp, end = 16.dp)
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(TealGradient)
            ) {
                Icon(Icons.Default.ArrowForward, contentDescription = "رجوع", tint = Color.White)
            }

            if (currentScreen != ScreenType.SETTINGS) {
                IconButton(
                    onClick = { navStack.add(ScreenType.SETTINGS) },
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(top = 16.dp, start = 16.dp)
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(TealGradient)
                ) {
                    Icon(Icons.Default.Settings, contentDescription = "الإعدادات", tint = Color.White)
                }
            }

            if (exitConfirmDialog) {
                AlertDialog(
                    onDismissRequest = { exitConfirmDialog = false },
                    title = { Text("هل تريد الخروج من التطبيق", fontWeight = FontWeight.Bold) },
                    confirmButton = {
                        Button(
                            onClick = {
                                exitConfirmDialog = false
                                onFinishApp()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00C4A7))
                        ) { Text("✓ نعم") }
                    },
                    dismissButton = {
                        OutlinedButton(onClick = { exitConfirmDialog = false }) { Text("✕ لا") }
                    },
                    containerColor = Color(0xFF161A22)
                )
            }

            if (runningExitDialog) {
                AlertDialog(
                    onDismissRequest = { runningExitDialog = false },
                    title = { Text("عملية جارية في الخلفية", fontWeight = FontWeight.Bold) },
                    text = { Text("هناك عمليات تحميل وتحويل جارية، هل تريد المتابعة في الخلفية مع الإشعارات أم إيقافها؟") },
                    confirmButton = {
                        Button(
                            onClick = {
                                runningExitDialog = false
                                navStack.removeAt(navStack.size - 1)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00C4A7))
                        ) { Text("المتابعة بالخلفية") }
                    },
                    dismissButton = {
                        Button(
                            onClick = {
                                runningExitDialog = false
                                navStack.removeAt(navStack.size - 1)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444))
                        ) { Text("إيقاف العملية") }
                    },
                    containerColor = Color(0xFF161A22)
                )
            }
        }
    }
}

@Composable
fun HomeScreen(
    onDownloadClick: () -> Unit,
    onConvertClick: () -> Unit,
    onGalleryClick: () -> Unit
) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier.widthIn(max = 380.dp).padding(horizontal = 16.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.85f)
                    .height(76.dp)
                    .clip(Blob2Shape)
                    .background(BlobGradient)
                    .clickable { onDownloadClick() },
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Download, contentDescription = null, tint = Color.White)
                    Text("تحميل ملصقات", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(64.dp)
                        .clip(Blob2Shape)
                        .background(BlobGradient)
                        .clickable { onConvertClick() },
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Default.Autorenew, contentDescription = null, tint = Color.White, modifier = Modifier.size(17.dp))
                        Text("تحويل الملصقات", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(64.dp)
                        .clip(Blob2Shape)
                        .background(BlobGradient)
                        .clickable { onGalleryClick() },
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = null, tint = Color.White, modifier = Modifier.size(17.dp))
                        Text("معرض الملصقات", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
fun GalleryScreen(
    onOpenFolder: () -> Unit,
    onOpenFavorites: () -> Unit
) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(22.dp),
            modifier = Modifier.widthIn(max = 300.dp).padding(horizontal = 16.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(76.dp)
                    .clip(Blob2Shape)
                    .background(BlobGradient)
                    .clickable { onOpenFolder() },
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, tint = Color.White)
                    Text("فتح مجلد", fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(76.dp)
                    .clip(Blob2Shape)
                    .background(BlobGradient)
                    .clickable { onOpenFavorites() },
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Star, contentDescription = null, tint = Color.White)
                    Text("الملصقات المفضلة", fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                }
            }
        }
    }
}

@Composable
fun TelegramDownloadScreen() {
    val context = LocalContext.current
    var linkInput by remember { mutableStateOf("") }
    var saveJson by remember { mutableStateOf(true) }
    var saveOriginal by remember { mutableStateOf(false) }

    val dlState by TelegramDownloadService.progressState.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = 76.dp, start = 12.dp, end = 12.dp, bottom = 14.dp)
    ) {
        Card(
            modifier = Modifier.fillMaxSize(),
            colors = CardDefaults.cardColors(containerColor = DarkGlassBackground),
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconButton(
                        onClick = { saveJson = !saveJson },
                        modifier = Modifier.size(46.dp).clip(CircleShape).background(TealGradient)
                    ) {
                        Icon(Icons.Default.Tune, contentDescription = "خيارات الحفظ", tint = Color.White)
                    }

                    OutlinedTextField(
                        value = linkInput,
                        onValueChange = { linkInput = it },
                        placeholder = { Text("الصق رابط حزمة تيليجرام هنا", fontSize = 13.sp) },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Color(0xFF00D4B4),
                            unfocusedBorderColor = Color(0x6600D4B4)
                        ),
                        shape = RoundedCornerShape(12.dp)
                    )

                    IconButton(
                        onClick = {
                            val raw = linkInput.trim()
                            if (raw.isNotBlank()) {
                                val intent = Intent(context, TelegramDownloadService::class.java).apply {
                                    putExtra("link", raw)
                                    putExtra("token", "YOUR_BOT_TOKEN")
                                    putExtra("destDir", Environment.getExternalStorageDirectory().absolutePath + "/Download")
                                    putExtra("saveJson", saveJson)
                                    putExtra("saveOriginal", saveOriginal)
                                }
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                    context.startForegroundService(intent)
                                } else {
                                    context.startService(intent)
                                }
                                linkInput = ""
                            }
                        },
                        modifier = Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).background(TealGradient)
                    ) {
                        Icon(Icons.Default.Download, contentDescription = "بدء التحميل", tint = Color.White)
                    }
                }

                Card(
                    modifier = Modifier.fillMaxWidth().height(42.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0x8C0C0E14)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = dlState.packName.ifBlank { "—" },
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            fontSize = 15.sp
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(modifier = Modifier.weight(1f).height(24.dp), contentAlignment = Alignment.CenterStart) {
                        LinearProgressIndicator(
                            progress = { dlState.progress / 100f },
                            modifier = Modifier.fillMaxWidth().height(16.dp).clip(CircleShape),
                            color = Color(0xFF00E5C3),
                            trackColor = Color(0x66000000)
                        )
                        Text(
                            "🏃🏻",
                            fontSize = 18.sp,
                            modifier = Modifier.padding(start = (dlState.progress * 2.2).coerceAtMost(220.0).dp)
                        )
                    }
                    Text("${dlState.progress}%", fontWeight = FontWeight.Bold, color = Color(0xFF9FF7E8))
                }

                Row(modifier = Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Card(modifier = Modifier.weight(1f).fillMaxHeight(), colors = CardDefaults.cardColors(containerColor = Color(0x8C0C0E14))) {
                        Column(modifier = Modifier.padding(8.dp)) {
                            Text("سجل التحميل", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = Color.White)
                            LazyColumn(modifier = Modifier.weight(1f)) {
                                items(dlState.dlLog) { (name, ok) ->
                                    Text(
                                        text = "${if (ok) "✓" else "✕"} $name",
                                        fontSize = 11.sp,
                                        color = if (ok) Color(0xFF4ADE80) else Color(0xFFFF8293),
                                        maxLines = 1
                                    )
                                }
                            }
                            Text("نجح ${dlState.dlOk} · فشل ${dlState.dlFail}", fontSize = 11.sp, color = Color.LightGray)
                        }
                    }

                    Card(modifier = Modifier.weight(1f).fillMaxHeight(), colors = CardDefaults.cardColors(containerColor = Color(0x8C0C0E14))) {
                        Column(modifier = Modifier.padding(8.dp)) {
                            Text("سجل التحويل", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = Color.White)
                            LazyColumn(modifier = Modifier.weight(1f)) {
                                items(dlState.cvLog) { (name, ok) ->
                                    Text(
                                        text = "${if (ok) "✓" else "✕"} $name",
                                        fontSize = 11.sp,
                                        color = if (ok) Color(0xFF4ADE80) else Color(0xFFFF8293),
                                        maxLines = 1
                                    )
                                }
                            }
                            Text("نجح ${dlState.cvOk} · فشل ${dlState.cvFail}", fontSize = 11.sp, color = Color.LightGray)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun InternalFileBrowserScreen(onFolderSelected: (File) -> Unit) {
    val initialDir = remember { Environment.getExternalStorageDirectory() }
    var currentDir by remember { mutableStateOf(initialDir) }
    var filesList by remember { mutableStateOf<List<File>>(emptyList()) }

    LaunchedEffect(currentDir) {
        filesList = (currentDir.listFiles() ?: emptyArray())
            .sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = 76.dp, start = 12.dp, end = 12.dp, bottom = 14.dp)
    ) {
        Card(
            modifier = Modifier.fillMaxSize(),
            colors = CardDefaults.cardColors(containerColor = DarkGlassBackground),
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconButton(
                        onClick = { currentDir.parentFile?.let { currentDir = it } },
                        enabled = currentDir.parentFile != null
                    ) {
                        Icon(Icons.Default.ArrowUpward, contentDescription = "أعلى", tint = Color.White)
                    }
                    Text(
                        currentDir.name.ifBlank { "ذاكرة الهاتف" },
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier.weight(1f),
                        maxLines = 1
                    )
                }

                LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(filesList) { file ->
                        if (file.isDirectory) {
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { currentDir = file },
                                colors = CardDefaults.cardColors(containerColor = Color(0x660C0E14))
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(Icons.Default.Folder, contentDescription = null, tint = Color(0xFFFBBF24))
                                    Text(file.name, color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                    Icon(Icons.Default.ChevronLeft, contentDescription = null, tint = Color.Gray)
                                }
                            }
                        }
                    }
                }

                Button(
                    onClick = { onFolderSelected(currentDir) },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00C4A7)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("فتح هذا المجلد للعرض", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun FolderGridScreen(
    folderPath: String,
    onStickerClick: (String) -> Unit
) {
    var stickers by remember { mutableStateOf<List<StickerFileItem>>(emptyList()) }
    var selectedList by remember { mutableStateOf<Set<String>>(emptySet()) }

    LaunchedEffect(folderPath) {
        stickers = FileOperations.listJsonFilesDirect(folderPath)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = 74.dp, start = 10.dp, end = 10.dp, bottom = 10.dp)
    ) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(4),
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(stickers) { item ->
                val isSelected = selectedList.contains(item.path)
                Card(
                    modifier = Modifier
                        .aspectRatio(1f)
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onLongPress = { selectedList = selectedList + item.path },
                                onTap = {
                                    if (selectedList.isNotEmpty()) {
                                        selectedList = if (isSelected) selectedList - item.path else selectedList + item.path
                                    } else {
                                        onStickerClick(item.path)
                                    }
                                }
                            )
                        },
                    border = if (isSelected) BorderStroke(2.dp, Color(0xFF00E5C3)) else null,
                    colors = CardDefaults.cardColors(containerColor = CardGlassBackground)
                ) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(item.name.take(12), color = Color.White, fontSize = 11.sp, textAlign = TextAlign.Center)
                        if (isSelected) {
                            Icon(
                                Icons.Default.CheckCircle, contentDescription = null,
                                tint = Color(0xFF00D4B4),
                                modifier = Modifier.align(Alignment.TopStart).padding(4.dp).size(20.dp)
                            )
                        }
                    }
                }
            }
        }

        AnimatedVisibility(visible = selectedList.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xE60C222A))
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                IconButton(onClick = { selectedList = emptySet() }) {
                    Icon(Icons.Default.Close, contentDescription = "إلغاء", tint = Color.White)
                }
                Text("${selectedList.size}/${stickers.size}", color = Color(0xFF9FF7E8), fontWeight = FontWeight.Bold)
                IconButton(onClick = { /* حذف */ }) {
                    Icon(Icons.Default.Delete, contentDescription = "حذف", tint = Color(0xFFFF8293))
                }
            }
        }
    }
}

@Composable
fun SingleViewerScreen(
    stickerPath: String,
    onBack: () -> Unit
) {
    val file = remember(stickerPath) { File(stickerPath) }
    val composition by rememberLottieComposition(
        if (file.exists()) LottieCompositionSpec.File(file.absolutePath)
        else LottieCompositionSpec.RawRes(0)
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = 76.dp, start = 12.dp, end = 12.dp, bottom = 14.dp)
    ) {
        Card(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = Color(0x660C1016)),
            shape = RoundedCornerShape(20.dp)
        ) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                LottieAnimation(
                    composition = composition,
                    iterations = LottieConstants.IterateForever,
                    modifier = Modifier.fillMaxSize(0.85f)
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xB3120F0A))
                .padding(8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { /* حذف */ }, modifier = Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).background(TealGradient)) {
                Icon(Icons.Default.Delete, contentDescription = "حذف", tint = Color.White)
            }
            IconButton(onClick = { /* نقل */ }, modifier = Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).background(TealGradient)) {
                Icon(Icons.Default.DriveFileMove, contentDescription = "نقل", tint = Color.White)
            }
            IconButton(onClick = { /* نسخ */ }, modifier = Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).background(TealGradient)) {
                Icon(Icons.Default.ContentCopy, contentDescription = "نسخ", tint = Color.White)
            }
            IconButton(onClick = { /* مشاركة */ }, modifier = Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).background(TealGradient)) {
                Icon(Icons.Default.Share, contentDescription = "مشاركة", tint = Color.White)
            }
            IconButton(onClick = { /* تحرير */ }, modifier = Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).background(TealGradient)) {
                Icon(Icons.Default.Edit, contentDescription = "تحرير", tint = Color.White)
            }
            IconButton(onClick = { /* مفضلة */ }, modifier = Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).background(TealGradient)) {
                Icon(Icons.Default.Star, contentDescription = "مفضلة", tint = Color.White)
            }
        }
    }
}

@Composable
fun SettingsScreen() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = 76.dp, start = 12.dp, end = 12.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        val settingsItems = listOf(
            "طريقة الفرز" to "بالاسم تصاعدي",
            "رمز التوكن" to "غير مضاف",
            "مجلد حفظ الحزم الأصلية" to "Original_Packs",
            "مجلد حفظ حزم JSON" to "Stickers_JSON",
            "مجلد حفظ السجلات" to "StickerStudio_Logs",
            "مجلد حفظ التحرير" to "Edited_Stickers"
        )

        settingsItems.forEach { (title, value) ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xB80E121A)),
                shape = RoundedCornerShape(14.dp)
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(title, fontWeight = FontWeight.Bold, color = Color.White, fontSize = 14.sp)
                        Text(value, color = Color(0xFF5EEAD4), fontSize = 12.sp)
                    }
                    Button(
                        onClick = { /* تعديل */ },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00C4A7)),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("تعديل", fontSize = 12.sp)
                    }
                }
            }
        }
    }
}
