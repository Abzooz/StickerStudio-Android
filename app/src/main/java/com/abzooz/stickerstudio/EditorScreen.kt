package com.abzooz.stickerstudio

import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.airbnb.lottie.compose.*
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun EditorScreen(
    item: StickerFileItem,
    initialJsonText: String,
    onToast: (String) -> Unit,
    onPickSaveFolderAndWrite: (String, String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val engine = remember(item.path) { LottieEditorEngine(initialJsonText) }
    var previewJson by remember(item.path) { mutableStateOf(engine.prepareJson()) }
    var tick by remember { mutableIntStateOf(0) }
    var isPlaying by remember { mutableStateOf(true) }
    var isLoop by remember { mutableStateOf(true) }
    var activeTab by remember { mutableStateOf("colors") }

    var advSize by remember { mutableFloatStateOf(engine.sizePct) }
    var advPosX by remember { mutableFloatStateOf(engine.posX) }
    var advPosY by remember { mutableFloatStateOf(engine.posY) }
    var advRotate by remember { mutableFloatStateOf(engine.rotateDeg) }
    var advSpeed by remember { mutableFloatStateOf(engine.speedMult) }
    var flipH by remember { mutableStateOf(engine.flipH) }
    var flipV by remember { mutableStateOf(engine.flipV) }
    var bgMode by remember { mutableStateOf(engine.bgMode) }
    var bgHex by remember { mutableStateOf(engine.bgHex) }

    var colors by remember { mutableStateOf(engine.collectColors()) }
    var cpTarget by remember { mutableStateOf<EditorColorItem?>(null) }

    var shapes by remember { mutableStateOf(engine.collectShapePaths()) }
    var selShape by remember { mutableStateOf<EditorShapePath?>(null) }

    var textLayers by remember { mutableStateOf(engine.collectTextLayers()) }
    var selText by remember { mutableStateOf(textLayers.firstOrNull()) }
    var textInp by remember { mutableStateOf(selText?.text ?: "") }

    var images by remember { mutableStateOf(engine.collectImageAssets()) }
    var selImg by remember { mutableStateOf(images.firstOrNull()) }
    var pendingImg by remember { mutableStateOf<Uri?>(null) }
    val imgPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { pendingImg = it }

    var layers by remember { mutableStateOf(engine.collectEditableLayers()) }
    var selLayer by remember { mutableStateOf(layers.firstOrNull()) }
    var layerOp by remember { mutableFloatStateOf((selLayer?.opacity ?: 100).toFloat()) }

    var dStart by remember { mutableStateOf(engine.getStartFrame().toString()) }
    var dEnd by remember { mutableStateOf(engine.getEndFrame().toString()) }

    fun sync() {
        previewJson = engine.prepareJson(); tick++
        advSize = engine.sizePct; advPosX = engine.posX; advPosY = engine.posY
        advRotate = engine.rotateDeg; advSpeed = engine.speedMult
        flipH = engine.flipH; flipV = engine.flipV
        bgMode = engine.bgMode; bgHex = engine.bgHex
        colors = engine.collectColors()
        shapes = engine.collectShapePaths()
        textLayers = engine.collectTextLayers()
        selText = textLayers.firstOrNull()
        textInp = selText?.text ?: ""
        images = engine.collectImageAssets()
        selImg = images.firstOrNull()
        layers = engine.collectEditableLayers()
        dStart = engine.getStartFrame().toString()
        dEnd = engine.getEndFrame().toString()
    }

    val comp by rememberLottieComposition(LottieCompositionSpec.JsonString(previewJson))
    val anim = animateLottieCompositionAsState(
        comp,
        isPlaying = isPlaying,
        iterations = if (isLoop) LottieConstants.IterateForever else 1,
        speed = advSpeed
    )
    var manualP by remember { mutableFloatStateOf(0f) }
    var scrubbing by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .padding(top = 72.dp, start = 10.dp, end = 10.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Card(
            Modifier.fillMaxWidth().height(175.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0x880A0E14)),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, Color(0x38FFE096))
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                LottieAnimation(
                    comp,
                    progress = { if (scrubbing) manualP else anim.progress },
                    modifier = Modifier.fillMaxSize(0.9f)
                )
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = CardGlassBackground),
            shape = RoundedCornerShape(13.dp)
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // الأزرار الثلاثة بحجم أنيق (29dp) وفواصل وتباعد صريح 8dp
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        Modifier
                            .size(29.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(TealGradient)
                            .clickable { scrubbing = false; isPlaying = !isPlaying },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = "تشغيل/إيقاف",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }

                    Box(
                        Modifier
                            .size(29.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0x33FFFFFF))
                            .clickable { isPlaying = false; scrubbing = true; manualP = 0f },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.Stop,
                            contentDescription = "إيقاف",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }

                    Box(
                        Modifier
                            .size(29.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (engine.canUndo) Color(0x33FFFFFF) else Color(0x18FFFFFF))
                            .clickable(enabled = engine.canUndo) {
                                if (engine.undo()) { sync(); onToast("تم التراجع") }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.Undo,
                            contentDescription = "تراجع",
                            tint = if (engine.canUndo) Color.White else Color.Gray,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                Spacer(Modifier.width(10.dp))

                Checkbox(
                    checked = isLoop,
                    onCheckedChange = { isLoop = it },
                    modifier = Modifier.size(24.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text("تكرار", fontSize = 11.sp, color = Color.White)

                Spacer(Modifier.width(8.dp))

                Slider(
                    value = if (scrubbing) manualP else anim.progress,
                    onValueChange = { isPlaying = false; scrubbing = true; manualP = it },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(13.dp))
                .background(DarkGlassBackground)
                .border(1.dp, Color(0x30FFE096), RoundedCornerShape(13.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf(
                "advanced" to "متقدمة",
                "colors" to "الألوان",
                "shapes" to "الأشكال",
                "text" to "النصوص",
                "images" to "الصور"
            ).forEach { (k, lbl) ->
                val on = activeTab == k
                Box(
                    Modifier
                        .weight(1f)
                        .height(36.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .then(if (on) Modifier.background(TealGradient) else Modifier)
                        .clickable { activeTab = k },
                    contentAlignment = Alignment.Center
                ) {
                    Text(lbl, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (on) Color.White else Color(0xFFC5C0B0))
                }
            }
        }

        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            when (activeTab) {
                "advanced" -> Card(
                    colors = CardDefaults.cardColors(containerColor = CardGlassBackground),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        EdSlider("الحجم", advSize, 10f..400f, "${advSize.roundToInt()}%", { engine.pushSnapshot() }) {
                            advSize = it; engine.sizePct = it; engine.applyGlobalControls(); previewJson = engine.prepareJson()
                        }
                        EdSlider("موضع X", advPosX, -300f..300f, "${advPosX.roundToInt()}px", { engine.pushSnapshot() }) {
                            advPosX = it; engine.posX = it; engine.applyGlobalControls(); previewJson = engine.prepareJson()
                        }
                        EdSlider("موضع Y", advPosY, -300f..300f, "${advPosY.roundToInt()}px", { engine.pushSnapshot() }) {
                            advPosY = it; engine.posY = it; engine.applyGlobalControls(); previewJson = engine.prepareJson()
                        }
                        EdSlider("التدوير", advRotate, -180f..180f, "${advRotate.roundToInt()}°", { engine.pushSnapshot() }) {
                            advRotate = it; engine.rotateDeg = it; engine.applyGlobalControls(); previewJson = engine.prepareJson()
                        }
                        EdSlider("السرعة", advSpeed, 0.2f..3f, "${(advSpeed * 10).roundToInt() / 10f}×", { engine.pushSnapshot() }) {
                            advSpeed = it; engine.speedMult = it; engine.applyGlobalControls(); previewJson = engine.prepareJson()
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = bgMode == "transparent",
                                onClick = { engine.pushSnapshot(); bgMode = "transparent"; engine.bgMode = "transparent"; engine.applyGlobalControls(); previewJson = engine.prepareJson() },
                                label = { Text("شفاف", fontSize = 11.sp) }
                            )
                            FilterChip(
                                selected = bgMode == "color" && bgHex == "#000000",
                                onClick = { engine.pushSnapshot(); bgMode = "color"; bgHex = "#000000"; engine.bgMode = "color"; engine.bgHex = "#000000"; engine.applyGlobalControls(); previewJson = engine.prepareJson() },
                                label = { Text("أسود", fontSize = 11.sp) }
                            )
                            FilterChip(
                                selected = bgMode == "color" && bgHex == "#FFFFFF",
                                onClick = { engine.pushSnapshot(); bgMode = "color"; bgHex = "#FFFFFF"; engine.bgMode = "color"; engine.bgHex = "#FFFFFF"; engine.applyGlobalControls(); previewJson = engine.prepareJson() },
                                label = { Text("أبيض", fontSize = 11.sp) }
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = flipH,
                                onClick = { engine.pushSnapshot(); flipH = !flipH; engine.flipH = flipH; engine.applyGlobalControls(); previewJson = engine.prepareJson() },
                                label = { Text("أفقي", fontSize = 11.sp) }
                            )
                            FilterChip(
                                selected = flipV,
                                onClick = { engine.pushSnapshot(); flipV = !flipV; engine.flipV = flipV; engine.applyGlobalControls(); previewJson = engine.prepareJson() },
                                label = { Text("عمودي", fontSize = 11.sp) }
                            )
                            Spacer(Modifier.weight(1f))
                            OutlinedButton(onClick = { engine.resetGlobalControls(); sync(); onToast("تمت إعادة الضبط") }) {
                                Text("إعادة ضبط", fontSize = 11.sp)
                            }
                        }
                    }
                }

                "colors" -> if (colors.isEmpty()) {
                    Text("لا توجد ألوان متجهة", color = Color.LightGray, modifier = Modifier.padding(12.dp))
                } else {
                    colors.forEach { ci ->
                        Card(
                            Modifier.fillMaxWidth().clickable { cpTarget = ci },
                            colors = CardDefaults.cardColors(containerColor = CardGlassBackground)
                        ) {
                            Row(
                                Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    Modifier
                                        .size(34.dp)
                                        .clip(RoundedCornerShape(9.dp))
                                        .background(Color(ci.rgb[0], ci.rgb[1], ci.rgb[2]))
                                        .border(1.dp, Color.White, RoundedCornerShape(9.dp))
                                )
                                Text(ci.hex, color = Color.White, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.weight(1f))
                                Text("تغيير", color = Color(0xFF5EEAD4), fontSize = 12.sp)
                            }
                        }
                    }
                }

                "shapes" -> if (shapes.isEmpty()) {
                    Text("لا توجد أشكال (Paths)", color = Color.LightGray, modifier = Modifier.padding(12.dp))
                } else {
                    shapes.forEach { s ->
                        Card(colors = CardDefaults.cardColors(containerColor = CardGlassBackground)) {
                            Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(s.label, color = Color.White, fontWeight = FontWeight.Bold)
                                    Text("${s.pointCount} نقطة", color = Color.LightGray, fontSize = 11.sp)
                                }
                                Button(
                                    onClick = { selShape = s },
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00C4A7))
                                ) { Text("النقاط", fontSize = 12.sp) }
                            }
                        }
                    }
                    selShape?.let { s ->
                        val pts = remember(s, tick) { engine.getShapePoints(s.pathObj) }
                        Card(colors = CardDefaults.cardColors(containerColor = CardGlassBackground)) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                pts.forEachIndexed { idx, (px, py) ->
                                    var xt by remember(idx, px) { mutableStateOf(px.roundToInt().toString()) }
                                    var yt by remember(idx, py) { mutableStateOf(py.roundToInt().toString()) }
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text("${idx + 1}", color = Color.White, modifier = Modifier.width(28.dp))
                                        OutlinedTextField(
                                            value = xt,
                                            onValueChange = {
                                                xt = it
                                                val nx = it.toFloatOrNull(); val ny = yt.toFloatOrNull()
                                                if (nx != null && ny != null) { engine.updateShapePoint(s.pathObj, idx, nx, ny); previewJson = engine.prepareJson() }
                                            },
                                            modifier = Modifier.weight(1f),
                                            singleLine = true
                                        )
                                        OutlinedTextField(
                                            value = yt,
                                            onValueChange = {
                                                yt = it
                                                val nx = xt.toFloatOrNull(); val ny = it.toFloatOrNull()
                                                if (nx != null && ny != null) { engine.updateShapePoint(s.pathObj, idx, nx, ny); previewJson = engine.prepareJson() }
                                            },
                                            modifier = Modifier.weight(1f),
                                            singleLine = true
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                "text" -> if (textLayers.isEmpty()) {
                    Text("لا توجد طبقات نصية", color = Color.LightGray, modifier = Modifier.padding(12.dp))
                } else {
                    textLayers.forEach { tl ->
                        Card(
                            Modifier.fillMaxWidth().clickable { selText = tl; textInp = tl.text },
                            colors = CardDefaults.cardColors(containerColor = CardGlassBackground)
                        ) {
                            Column(Modifier.padding(10.dp)) {
                                Text(tl.name, color = Color.White, fontWeight = FontWeight.Bold)
                                Text(tl.text, color = Color(0xFF5EEAD4))
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(textInp, { textInp = it }, Modifier.weight(1f), singleLine = true)
                        Button(
                            onClick = { selText?.let { engine.setLayerText(it.layerObj, textInp); sync(); onToast("تم تحديث النص") } },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00C4A7))
                        ) { Text("تحديث") }
                    }
                }

                "images" -> if (images.isEmpty()) {
                    Text("لا توجد صور مدمجة", color = Color.LightGray, modifier = Modifier.padding(12.dp))
                } else {
                    images.forEach { im ->
                        Card(
                            Modifier.fillMaxWidth().clickable { selImg = im },
                            border = if (im.assetObj === selImg?.assetObj) BorderStroke(1.5.dp, Color(0xFF00D4B4)) else null,
                            colors = CardDefaults.cardColors(containerColor = CardGlassBackground)
                        ) {
                            Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                val bmp = remember(im.dataUri) {
                                    try {
                                        val r = Base64.decode(im.dataUri.substringAfter("base64,"), Base64.DEFAULT)
                                        BitmapFactory.decodeByteArray(r, 0, r.size)?.asImageBitmap()
                                    } catch (_: Exception) { null }
                                }
                                if (bmp != null) Image(bmp, null, Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)))
                                else Icon(Icons.Default.Image, null, tint = Color.White)
                                Text("${im.id} (${im.w}×${im.h})", color = Color.White)
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { imgPicker.launch("image/*") }, modifier = Modifier.weight(1f)) {
                            Text(if (pendingImg != null) "تم الاختيار ✓" else "اختر صورة")
                        }
                        Button(
                            onClick = {
                                val u = pendingImg; val t = selImg
                                if (u != null && t != null) try {
                                    val b = context.contentResolver.openInputStream(u)?.use { it.readBytes() }
                                    if (b != null) {
                                        val bm = BitmapFactory.decodeByteArray(b, 0, b.size)
                                        engine.replaceImageAsset(t.assetObj, "data:image/png;base64," + Base64.encodeToString(b, Base64.NO_WRAP), bm?.width ?: t.w, bm?.height ?: t.h)
                                        bm?.recycle(); pendingImg = null; sync(); onToast("تم استبدال الصورة")
                                    }
                                } catch (_: Exception) { onToast("تعذر قراءة الصورة") } else onToast("اختر صورة أولاً")
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00C4A7))
                        ) { Text("استبدال") }
                    }
                }
            }

            Card(colors = CardDefaults.cardColors(containerColor = CardGlassBackground), shape = RoundedCornerShape(14.dp)) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("الطبقات", color = Color(0xFF9FF7E8), fontWeight = FontWeight.Bold)
                    layers.forEach { l ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (l.ind == selLayer?.ind) Color(0x2800D4B4) else Color(0x14FFFFFF))
                                .clickable { selLayer = l; layerOp = l.opacity.toFloat() }
                                .padding(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton({ engine.toggleLayerHidden(l.ind); sync() }, Modifier.size(32.dp)) {
                                Icon(if (l.hidden) Icons.Default.VisibilityOff else Icons.Default.Visibility, null, tint = Color.White)
                            }
                            Text("${l.name} (${if (l.hidden) 0 else l.opacity}%)", color = Color.White, fontSize = 12.5.sp, modifier = Modifier.weight(1f))
                            IconButton({ engine.deleteLayer(l.layerObj); sync() }, Modifier.size(32.dp)) {
                                Icon(Icons.Default.Delete, null, tint = ErrorPink)
                            }
                        }
                    }
                    EdSlider("الشفافية", layerOp, 0f..100f, "${layerOp.roundToInt()}%", { engine.pushSnapshot() }) {
                        layerOp = it
                        selLayer?.let { l -> engine.setLayerOpacity(l.layerObj, it.roundToInt()); previewJson = engine.prepareJson(); layers = engine.collectEditableLayers() }
                    }
                }
            }

            Card(colors = CardDefaults.cardColors(containerColor = CardGlassBackground), shape = RoundedCornerShape(14.dp)) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("المدة (الفريمات)", color = Color(0xFF9FF7E8), fontWeight = FontWeight.Bold)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(dStart, { dStart = it }, Modifier.weight(1f), singleLine = true, label = { Text("من") })
                        OutlinedTextField(dEnd, { dEnd = it }, Modifier.weight(1f), singleLine = true, label = { Text("إلى") })
                        Button(
                            onClick = {
                                val s = dStart.toIntOrNull(); val e = dEnd.toIntOrNull()
                                if (s != null && e != null && s >= 0 && e > s) { engine.applyDuration(s, e); sync(); onToast("تم تطبيق المدة") }
                                else onToast("قيم غير صحيحة")
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00C4A7))
                        ) { Text("تطبيق") }
                    }
                }
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(DarkGlassBackground)
                .border(1.dp, Color(0x33FFE096), RoundedCornerShape(14.dp))
                .padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Button(
                onClick = { scope.launch { onToast(if (FileOperations.writeText(context, item.path, engine.prepareJson())) "تم الحفظ في الملف الأصلي" else "تعذر الحفظ") } },
                modifier = Modifier.weight(1f).height(44.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00C4A7)),
                contentPadding = PaddingValues(2.dp)
            ) { Text("حفظ في الأصلي", fontSize = 11.5.sp) }

            OutlinedButton(
                onClick = {
                    val txt = engine.prepareJson()
                    val folder = SettingsManager.getFolderPath(context, "folder_edit", "")
                    if (folder.isNotBlank()) scope.launch {
                        val nm = FileOperations.saveTextAsCopy(context, folder, item.name, txt)
                        onToast(if (nm != null) "تم حفظ النسخة: $nm" else "تعذر الحفظ")
                    } else onPickSaveFolderAndWrite(item.name, txt)
                },
                modifier = Modifier.weight(1f).height(44.dp),
                contentPadding = PaddingValues(2.dp)
            ) { Text("حفظ كنسخة", fontSize = 11.5.sp, color = Color.White) }

            OutlinedButton(
                onClick = { FileOperations.shareRawJsonText(context, item.name, engine.prepareJson()) },
                modifier = Modifier.weight(0.8f).height(44.dp),
                contentPadding = PaddingValues(2.dp)
            ) { Text("مشاركة", fontSize = 11.5.sp, color = Color.White) }
        }
    }

    cpTarget?.let { t ->
        ColorPickerDialog(t.rgb, { cpTarget = null }) { rgb, a ->
            val n = engine.replaceColor(t.rgb, rgb, a)
            cpTarget = null; sync(); onToast("تم تطبيق اللون على $n موضع")
        }
    }
}

@Composable
private fun EdSlider(
    lbl: String, v: Float, r: ClosedFloatingPointRange<Float>, disp: String,
    onStart: () -> Unit, onChg: (Float) -> Unit
) {
    var started by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(lbl, fontSize = 11.5.sp, color = Color.White, modifier = Modifier.width(62.dp))
        Slider(
            value = v.coerceIn(r.start, r.endInclusive),
            onValueChange = { if (!started) { started = true; onStart() }; onChg(it) },
            onValueChangeFinished = { started = false },
            valueRange = r,
            modifier = Modifier.weight(1f)
        )
        Text(disp, fontSize = 11.sp, color = Color(0xFF5EEAD4), modifier = Modifier.width(44.dp))
    }
}

@Composable
fun ColorPickerDialog(
    init: FloatArray,
    onDismiss: () -> Unit,
    onConfirm: (FloatArray, Float) -> Unit
) {
    val hsv = remember(init) {
        FloatArray(3).also {
            android.graphics.Color.RGBToHSV(
                (init[0] * 255).roundToInt(),
                (init[1] * 255).roundToInt(),
                (init[2] * 255).roundToInt(),
                it
            )
        }
    }
    var h by remember { mutableFloatStateOf(hsv[0]) }
    var s by remember { mutableFloatStateOf(hsv[1]) }
    var v by remember { mutableFloatStateOf(hsv[2]) }
    var a by remember { mutableFloatStateOf(1f) }
    val cInt = android.graphics.Color.HSVToColor(floatArrayOf(h, s, v))
    val rgb = floatArrayOf(
        android.graphics.Color.red(cInt) / 255f,
        android.graphics.Color.green(cInt) / 255f,
        android.graphics.Color.blue(cInt) / 255f
    )
    var hex by remember(cInt) { mutableStateOf(LottieEditorEngine.rgbToHex(rgb)) }

    Dialog(onDismissRequest = onDismiss) {
        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xF512161E)),
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.5.dp, Color(0xFF00D4B4))
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(150.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Brush.horizontalGradient(listOf(Color.White, Color.hsv(h, 1f, 1f))))
                        .pointerInput(Unit) {
                            detectDragGestures { ch, _ ->
                                ch.consume()
                                s = (ch.position.x / size.width).coerceIn(0f, 1f)
                                v = 1f - (ch.position.y / size.height).coerceIn(0f, 1f)
                            }
                        }
                        .pointerInput(Unit) {
                            detectTapGestures { p ->
                                s = (p.x / size.width).coerceIn(0f, 1f)
                                v = 1f - (p.y / size.height).coerceIn(0f, 1f)
                            }
                        }
                ) {
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black))))
                    Canvas(Modifier.fillMaxSize()) {
                        drawCircle(Color.White, 9.dp.toPx(), Offset(s * size.width, (1f - v) * size.height), style = Stroke(2.5.dp.toPx()))
                    }
                }
                Slider(h, { h = it }, valueRange = 0f..360f)
                Slider(a, { a = it }, valueRange = 0f..1f)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(Color(rgb[0], rgb[1], rgb[2], a))
                            .border(1.dp, Color.White, RoundedCornerShape(9.dp))
                    )
                    OutlinedTextField(
                        value = hex,
                        onValueChange = {
                            hex = it
                            if (it.matches(Regex("^#[0-9a-fA-F]{6}$"))) {
                                val nr = LottieEditorEngine.hexToRgb(it)
                                val nh = FloatArray(3)
                                android.graphics.Color.RGBToHSV((nr[0] * 255).roundToInt(), (nr[1] * 255).roundToInt(), (nr[2] * 255).roundToInt(), nh)
                                h = nh[0]; s = nh[1]; v = nh[2]
                            }
                        },
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ onConfirm(rgb, a) }, Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00C4A7))) {
                        Text("OK")
                    }
                    OutlinedButton(onDismiss, Modifier.weight(1f)) {
                        Text("CANCEL", color = Color.White)
                    }
                }
            }
        }
    }
}