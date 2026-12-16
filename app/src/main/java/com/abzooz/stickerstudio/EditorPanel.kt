package com.abzooz.stickerstudio

import android.net.Uri
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.airbnb.lottie.LottieAnimationView
import com.airbnb.lottie.LottieCompositionFactory
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Locale

private data class JsonShape(val obj: JSONObject, val parent: JSONArray, val index: Int, val label: String)
private data class JsonLayer(val obj: JSONObject, val index: Int, val label: String)
private data class GlobalTransformState(val size: Float, val x: Float, val y: Float, val rotation: Float, val flipH: Boolean, val flipV: Boolean)
private fun colorHex(a: JSONArray): String {
    if (a.length() < 3) return "#000000"
    return String.format(Locale.US, "#%02X%02X%02X", (a.optDouble(0)*255).toInt().coerceIn(0,255), (a.optDouble(1)*255).toInt().coerceIn(0,255), (a.optDouble(2)*255).toInt().coerceIn(0,255))
}
private fun hexRgb(s: String): List<Double>? {
    val v = s.trim().removePrefix("#")
    if (!v.matches(Regex("[0-9a-fA-F]{6}"))) return null
    return listOf(v.substring(0,2).toInt(16)/255.0, v.substring(2,4).toInt(16)/255.0, v.substring(4,6).toInt(16)/255.0)
}
private fun walkJson(value: Any?, parentKey: String? = null, visit: (JSONObject, String?) -> Unit) {
    when (value) {
        is JSONObject -> { visit(value, parentKey); val keys=value.keys(); while(keys.hasNext()){ val k=keys.next(); walkJson(value.opt(k), k, visit) } }
        is JSONArray -> for(i in 0 until value.length()) walkJson(value.opt(i), parentKey, visit)
    }
}
private fun findColors(root: JSONObject): List<String> {
    val out=linkedSetOf<String>()
    walkJson(root) { obj, key ->
        if (key=="c" && obj.optInt("a", -1)==0) (obj.opt("k") as? JSONArray)?.let { if(it.length()>=4 && it.opt(0) is Number) out += colorHex(it) }
        if (key=="c" && obj.optInt("a", -1)==1) (obj.opt("k") as? JSONArray)?.let { arr ->
            for(i in 0 until arr.length()) { val kf=arr.optJSONObject(i); val s=kf?.optJSONArray("s")?.optJSONArray(0); val e=kf?.optJSONArray("e")?.optJSONArray(0); if(s!=null && s.length()>=4) out+=colorHex(s); if(e!=null && e.length()>=4) out+=colorHex(e) }
        }
    }
    return out.sorted()
}
private fun replaceJsonColor(root: JSONObject, old: String, new: String, newAlpha: Double): Int {
    val oldRgb=hexRgb(old) ?: return 0; val newRgb=hexRgb(new) ?: return 0; var count=0
    fun set(arr: JSONArray?) { if(arr==null || arr.length()<3) return; val close=(0..2).all { kotlin.math.abs(arr.optDouble(it)-oldRgb[it])<0.01 }; if(close){ for(i in 0..2) arr.put(i,newRgb[i]); if(arr.length()>3) arr.put(3,newAlpha.coerceIn(0.0,1.0)); count++ } }
    walkJson(root) { obj,key ->
        if(key=="c" && obj.optInt("a",-1)==0) set(obj.optJSONArray("k"))
        if(key=="c" && obj.optInt("a",-1)==1) obj.optJSONArray("k")?.let { a -> for(i in 0 until a.length()){ val k=a.optJSONObject(i); set(k?.optJSONArray("s")?.optJSONArray(0)); set(k?.optJSONArray("e")?.optJSONArray(0)) } }
    }
    return count
}
private fun collectShapes(root: JSONObject): List<JsonShape> {
    val result=mutableListOf<JsonShape>()
    fun walk(arr: JSONArray?, path: String) {
        if(arr==null) return
        for(i in 0 until arr.length()) {
            val o=arr.optJSONObject(i) ?: continue
            if(o.optString("ty")=="sh") result += JsonShape(o,arr,i,o.optString("nm").ifBlank { "Path ${result.size+1}" })
            if(o.optString("ty")=="gr") walk(o.optJSONArray("it"), "$path/$i")
        }
    }
    val layers=root.optJSONArray("layers") ?: return result
    for(i in 0 until layers.length()) { val l=layers.optJSONObject(i) ?: continue; if(l.optInt("ty")==4) walk(l.optJSONArray("shapes"), "Layer $i") }
    return result
}

private fun shapePointObjects(shape: JSONObject): List<JSONObject> {
    val ks=shape.optJSONObject("ks") ?: return emptyList()
    if(ks.optInt("a")==0) return listOfNotNull(ks.optJSONObject("k"))
    val frames=ks.optJSONArray("k") ?: return emptyList()
    return (0 until frames.length()).mapNotNull { frames.optJSONObject(it)?.optJSONArray("s")?.optJSONObject(0) }
}

private fun collectLayers(root: JSONObject): List<JsonLayer> {
    val a=root.optJSONArray("layers") ?: JSONArray(); val out=mutableListOf<JsonLayer>()
    for(i in 0 until a.length()) { val l=a.optJSONObject(i) ?: continue; if(l.optInt("ty")!=3 && !l.optString("nm").startsWith("__editor")) out+=JsonLayer(l,i,l.optString("nm").ifBlank { "Layer ${l.optInt("ind",i)}" }) }
    return out
}
private fun textValue(layer: JSONObject): String {
    val d=layer.optJSONObject("t")?.optJSONObject("d") ?: return ""
    val k=d.optJSONArray("k") ?: return ""
    val frame=k.optJSONObject(0) ?: return ""
    val sv=frame.opt("s")
    val first=when(sv) { is JSONObject -> sv; is JSONArray -> sv.optJSONObject(0); else -> null } ?: return ""
    return first.optString("t")
}
private fun setTextValue(layer: JSONObject, text: String) {
    val d=layer.optJSONObject("t")?.optJSONObject("d") ?: return
    val k=d.optJSONArray("k") ?: return
    for(i in 0 until k.length()) { val frame=k.optJSONObject(i); val sv=frame?.opt("s"); when(sv) { is JSONObject -> sv.put("t",text); is JSONArray -> sv.optJSONObject(0)?.put("t",text) } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditorPanel(
    file: StickerFile,
    jsonText: String,
    onJsonChange: (String) -> Unit,
    onSaveOriginal: () -> Unit,
    onSaveCopy: () -> Unit,
    onShare: () -> Unit,
    onChooseSave: () -> Unit
) {
    val context= LocalContext.current
    var data by remember(file.relativePath) { mutableStateOf(runCatching { JSONObject(jsonText) }.getOrElse { JSONObject() }) }
    val originalFrameRate = remember(file.relativePath) { data.optDouble("fr",60.0) }
    val savedRootState = remember(file.relativePath) {
        val root=(data.optJSONArray("layers")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.firstOrNull { it.optString("nm")=="__editorRoot" } })
        val ks=root?.optJSONObject("ks"); val scale=ks?.optJSONObject("s")?.optJSONArray("k"); val p=ks?.optJSONObject("p")?.optJSONArray("k"); val anchor=ks?.optJSONObject("a")?.optJSONArray("k")
        GlobalTransformState(kotlin.math.abs(scale?.optDouble(0,100.0) ?: 100.0).toFloat(), (p?.optDouble(0,0.0) ?: 0.0).minus(anchor?.optDouble(0,0.0) ?: 0.0).toFloat(), (p?.optDouble(1,0.0) ?: 0.0).minus(anchor?.optDouble(1,0.0) ?: 0.0).toFloat(), ks?.optJSONObject("r")?.optDouble("k",0.0)?.toFloat() ?: 0f, (scale?.optDouble(0,100.0) ?: 100.0)<0, (scale?.optDouble(1,100.0) ?: 100.0)<0)
    }
    val savedBackground = remember(file.relativePath) {
        val layers=data.optJSONArray("layers")
        val layer=layers?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.firstOrNull { it.optString("nm")=="__editorBg" } }
        var color="#000000"
        if(layer!=null) walkJson(layer) { obj,key -> if(key=="c" && obj.optInt("a")==0) obj.optJSONArray("k")?.let { if(it.length()>=3) color=colorHex(it) } }
        when { layer==null -> "transparent"; color.equals("#000000",true) -> "black"; color.equals("#FFFFFF",true) -> "white"; else -> "custom" } to color
    }
    var tab by remember(file.relativePath) { mutableStateOf("colors") }
    var status by remember(file.relativePath) { mutableStateOf("") }
    var play by remember(file.relativePath) { mutableStateOf(true) }
    var loop by remember(file.relativePath) { mutableStateOf(true) }
    var seek by remember(file.relativePath) { mutableFloatStateOf(0f) }
    var animationView by remember(file.relativePath) { mutableStateOf<LottieAnimationView?>(null) }
    var oldColor by remember(file.relativePath) { mutableStateOf("") }
    var newColor by remember(file.relativePath) { mutableStateOf("#FF0000") }
    var newAlpha by remember(file.relativePath) { mutableFloatStateOf(1f) }
    var selectedShape by remember(file.relativePath) { mutableStateOf<JsonShape?>(null) }
    var selectedText by remember(file.relativePath) { mutableStateOf<JsonLayer?>(null) }
    var textEdit by remember(file.relativePath) { mutableStateOf("") }
    var selectedImage by remember(file.relativePath) { mutableStateOf("") }
    var selectedLayer by remember(file.relativePath) { mutableStateOf<JsonLayer?>(null) }
    var opacity by remember(file.relativePath) { mutableFloatStateOf(100f) }
    var startFrame by remember(file.relativePath) { mutableStateOf(data.optInt("ip",0).toString()) }
    var endFrame by remember(file.relativePath) { mutableStateOf(data.optInt("op",90).toString()) }
    var size by remember(file.relativePath) { mutableFloatStateOf(savedRootState.size) }
    var posX by remember(file.relativePath) { mutableFloatStateOf(savedRootState.x) }; var posY by remember(file.relativePath) { mutableFloatStateOf(savedRootState.y) }
    var rotation by remember(file.relativePath) { mutableFloatStateOf(savedRootState.rotation) }; var speed by remember(file.relativePath) { mutableFloatStateOf(1f) }
    var flipH by remember(file.relativePath) { mutableStateOf(savedRootState.flipH) }; var flipV by remember(file.relativePath) { mutableStateOf(savedRootState.flipV) }
    var bg by remember(file.relativePath) { mutableStateOf(savedBackground.first) }; var bgHex by remember(file.relativePath) { mutableStateOf(savedBackground.second) }
    var pickedImage by remember(file.relativePath) { mutableStateOf<ByteArray?>(null) }; var pickedImageName by remember(file.relativePath) { mutableStateOf("") }
    var frameLabel by remember(file.relativePath) { mutableStateOf("0 / ${data.optInt("op",90)}") }

    fun commit() { val s=data.toString(); onJsonChange(s); status="تم تحديث بيانات الملصق" }
    fun setRootTransform() {
        val layers=data.optJSONArray("layers") ?: JSONArray().also { data.put("layers",it) }
        var root: JSONObject?=null
        for(i in 0 until layers.length()) if(layers.optJSONObject(i)?.optString("nm")=="__editorRoot") root=layers.optJSONObject(i)
        if(root==null) {
            var maxInd=0; for(i in 0 until layers.length()) maxInd=maxOf(maxInd,layers.optJSONObject(i)?.optInt("ind",0) ?: 0)
            val w=data.optDouble("w",512.0); val h=data.optDouble("h",512.0)
            val newRoot=JSONObject().apply { put("ddd",0); put("ind",maxInd+1); put("ty",3); put("nm","__editorRoot"); put("sr",1); put("ks",JSONObject().apply { put("o",JSONObject().put("a",0).put("k",100)); put("r",JSONObject().put("a",0).put("k",0)); put("p",JSONObject().put("a",0).put("k",JSONArray(listOf(w/2,h/2,0)))); put("a",JSONObject().put("a",0).put("k",JSONArray(listOf(w/2,h/2,0)))); put("s",JSONObject().put("a",0).put("k",JSONArray(listOf(100,100,100)))) }); put("ip",data.optDouble("ip",0.0)); put("op",data.optDouble("op",90.0)); put("st",0) }
            root=newRoot
            val rootInd=newRoot.optInt("ind")
            for(i in 0 until layers.length()) { val l=layers.optJSONObject(i) ?: continue; if(!l.has("parent") && l.optString("nm")!="__editorBg") l.put("parent",rootInd) }
            val wrapped=JSONArray().put(newRoot)
            for(i in 0 until layers.length()) wrapped.put(layers.opt(i))
            data.put("layers",wrapped)
        }
        val rootObj=root ?: return
        val w=data.optDouble("w",512.0); val h=data.optDouble("h",512.0); val ks=rootObj.optJSONObject("ks")!!
        ks.put("p",JSONObject().put("a",0).put("k",JSONArray(listOf(w/2+posX,h/2+posY,0))))
        ks.put("a",JSONObject().put("a",0).put("k",JSONArray(listOf(w/2,h/2,0))))
        ks.put("s",JSONObject().put("a",0).put("k",JSONArray(listOf(size*(if(flipH)-1 else 1),size*(if(flipV)-1 else 1),100))))
        ks.put("r",JSONObject().put("a",0).put("k",rotation))
        data.put("fr",(originalFrameRate*speed))
    }
    fun setBackground() {
        val layers=data.optJSONArray("layers") ?: return
        val kept=JSONArray(); for(i in 0 until layers.length()){ val l=layers.optJSONObject(i) ?: continue; if(l.optString("nm")!="__editorBg") kept.put(l) }
        data.put("layers",kept)
        if(bg=="transparent") return
        val rgb=hexRgb(when(bg){"black"->"#000000";"white"->"#FFFFFF";else->bgHex}) ?: return
        val w=data.optDouble("w",512.0); val h=data.optDouble("h",512.0)
        var maxInd=0; for(i in 0 until kept.length()) maxInd=maxOf(maxInd,kept.optJSONObject(i)?.optInt("ind",0) ?: 0)
        val transform=JSONObject().apply { put("ty","tr"); put("p",JSONObject().put("a",0).put("k",JSONArray(listOf(0,0,0)))); put("a",JSONObject().put("a",0).put("k",JSONArray(listOf(0,0,0)))); put("s",JSONObject().put("a",0).put("k",JSONArray(listOf(100,100,100)))); put("r",JSONObject().put("a",0).put("k",0)); put("o",JSONObject().put("a",0).put("k",100)) }
        val shape=JSONObject().apply { put("ty","gr"); put("it",JSONArray().put(JSONObject().apply { put("ty","rc"); put("p",JSONObject().put("a",0).put("k",JSONArray(listOf(0,0)))); put("s",JSONObject().put("a",0).put("k",JSONArray(listOf(w,h)))); put("r",JSONObject().put("a",0).put("k",0)) }).put(JSONObject().apply { put("ty","fl"); put("c",JSONObject().put("a",0).put("k",JSONArray(listOf(rgb[0],rgb[1],rgb[2],1)))); put("o",JSONObject().put("a",0).put("k",100)) }).put(transform)) }
        val layer=JSONObject().apply { put("ddd",0); put("ind",maxInd+1); put("ty",4); put("nm","__editorBg"); put("sr",1); put("ks",JSONObject().apply { put("o",JSONObject().put("a",0).put("k",100)); put("r",JSONObject().put("a",0).put("k",0)); put("p",JSONObject().put("a",0).put("k",JSONArray(listOf(w/2,h/2,0)))); put("a",JSONObject().put("a",0).put("k",JSONArray(listOf(0,0,0)))); put("s",JSONObject().put("a",0).put("k",JSONArray(listOf(100,100,100)))) }); put("shapes",JSONArray().put(shape)); put("ip",data.optDouble("ip",0.0)); put("op",data.optDouble("op",90.0)); put("st",0); put("bm",0) }
        data.put("layers",JSONArray().put(layer).also { a -> for(i in 0 until kept.length()) a.put(kept.opt(i)) })
    }

    val jsonForPreview = data.toString()
    val previewComposition by produceState<com.airbnb.lottie.LottieComposition?>(initialValue=null, jsonForPreview) {
        value=null
        val task=LottieCompositionFactory.fromJsonString(jsonForPreview, "editor-${file.relativePath}-${jsonForPreview.hashCode()}")
        task.addListener { value=it }
        task.addFailureListener { status="تعذر عرض هذا الملف" }
    }

    val imagePicker= rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if(uri!=null) { pickedImage=context.contentResolver.openInputStream(uri)?.use { input -> val out=ByteArrayOutputStream(); input.copyTo(out); out.toByteArray() }; pickedImageName=uri.lastPathSegment ?: "image" }
    }

    Column(Modifier.fillMaxSize(), verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp), horizontalAlignment=Alignment.CenterHorizontally) {
                Text(file.name, style=MaterialTheme.typography.labelMedium)
                AndroidView(factory={ ctx -> LottieAnimationView(ctx).apply { repeatCount=-1; animationView=this } }, update={ view ->
                    if(previewComposition!=null && view.composition!==previewComposition) view.setComposition(previewComposition!!)
                    view.repeatCount=if(loop) -1 else 0
                    if(play && previewComposition!=null && !view.isAnimating) view.playAnimation()
                    if(!play && view.isAnimating) view.pauseAnimation()
                }, modifier=Modifier.fillMaxWidth().height(190.dp))
                Row(verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    IconButton(onClick={ play=!play; if(play) animationView?.resumeAnimation() else animationView?.pauseAnimation() }) { Icon(if(play) Icons.Default.Pause else Icons.Default.PlayArrow,null) }
                    IconButton(onClick={ animationView?.progress=0f; animationView?.pauseAnimation(); play=false; seek=0f }) { Icon(Icons.Default.Stop,null) }
                    Row(verticalAlignment=Alignment.CenterVertically) { Checkbox(loop,{ loop=it; animationView?.repeatCount=if(it) -1 else 0 }); Text("تكرار") }
                    Slider(value=seek,onValueChange={ seek=it; animationView?.progress=it; animationView?.pauseAnimation(); play=false; frameLabel="${(it*data.optInt("op",90)).toInt()} / ${data.optInt("op",90)}" },modifier=Modifier.weight(1f))
                }
                Text(frameLabel, style=MaterialTheme.typography.labelSmall)
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            listOf("advanced" to "متقدمة", "colors" to "الألوان", "shapes" to "الأشكال", "text" to "النصوص", "images" to "الصور").forEach { (key,label) ->
                FilterChip(selected=tab==key,onClick={tab=key},label={Text(label)})
            }
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement=Arrangement.spacedBy(8.dp)) {
            when(tab) {
                "advanced" -> item {
                    Text("تحكمات متقدمة",style=MaterialTheme.typography.titleMedium)
                    EditorSlider("الحجم",size,10f,400f,"%") { size=it; setRootTransform(); commit() }
                    EditorSlider("الموضع X",posX,-300f,300f,"px") { posX=it; setRootTransform(); commit() }
                    EditorSlider("الموضع Y",posY,-300f,300f,"px") { posY=it; setRootTransform(); commit() }
                    EditorSlider("التدوير",rotation,-180f,180f,"°") { rotation=it; setRootTransform(); commit() }
                    EditorSlider("السرعة",speed,0.1f,3f,"×") { speed=it; setRootTransform(); commit() }
                    Text("الخلفية")
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) { listOf("transparent" to "شفاف","black" to "أسود","white" to "أبيض").forEach { (v,l)-> FilterChip(selected=bg==v,onClick={bg=v;setBackground();commit()},label={Text(l)}) } }
                    OutlinedTextField(bgHex,{bgHex=it},label={Text("لون مخصص (#RRGGBB)")},singleLine=true)
                    Button(onClick={bg="custom";setBackground();commit()}) { Text("تطبيق اللون") }
                    Row { FilterChip(selected=flipH,onClick={flipH=!flipH;setRootTransform();commit()},label={Text("أفقي")}); Spacer(Modifier.width(8.dp)); FilterChip(selected=flipV,onClick={flipV=!flipV;setRootTransform();commit()},label={Text("عمودي")}) }
                    OutlinedButton(onClick={
                        val layers=data.optJSONArray("layers") ?: JSONArray(); var rootInd=-1; val kept=JSONArray()
                        for(i in 0 until layers.length()) { val l=layers.optJSONObject(i) ?: continue; if(l.optString("nm")=="__editorRoot") rootInd=l.optInt("ind"); if(l.optString("nm")!="__editorRoot" && l.optString("nm")!="__editorBg") kept.put(l) }
                        if(rootInd>=0) for(i in 0 until kept.length()) { val l=kept.optJSONObject(i) ?: continue; if(l.optInt("parent",-999)==rootInd) l.remove("parent") }
                        data.put("layers",kept); data.put("fr",originalFrameRate)
                        size=100f;posX=0f;posY=0f;rotation=0f;speed=1f;flipH=false;flipV=false;bg="transparent";commit()
                    }) { Text("إعادة ضبط") }
                }
                "colors" -> item {
                    Text("الألوان الموجودة في الملف",style=MaterialTheme.typography.titleMedium)
                    val colors=findColors(data)
                    if(colors.isEmpty()) Text("ما فيه ألوان في هذا الملف")
                    colors.forEach { c -> Row(verticalAlignment=Alignment.CenterVertically) { Text(c,Modifier.weight(1f)); Button(onClick={oldColor=c;newColor=c}) { Text("اختيار") } } }
                    if(oldColor.isNotBlank()) {
                        Text("استبدال $oldColor")
                        OutlinedTextField(newColor,{newColor=it},label={Text("اللون الجديد")},singleLine=true)
                        EditorSlider("الشفافية",newAlpha*100f,0f,100f,"%") { newAlpha=it/100f }
                        Button(onClick={ val n=replaceJsonColor(data,oldColor,newColor,newAlpha.toDouble()); commit(); status="تم استبدال اللون في $n موضع" }) { Text("تطبيق اللون") }
                    }
                }
                "shapes" -> item {
                    Text("الأشكال والمسارات",style=MaterialTheme.typography.titleMedium)
                    val shapes=collectShapes(data)
                    if(shapes.isEmpty()) Text("ما فيه أشكال (paths) في هذا الملف")
                    shapes.forEach { sh -> Row(verticalAlignment=Alignment.CenterVertically) { Text(sh.label,Modifier.weight(1f)); Text("${sh.obj.optJSONObject("ks")?.optJSONObject("k")?.optJSONArray("v")?.length() ?: 0} points"); TextButton(onClick={selectedShape=sh}) { Text("Edit") } } }
                    selectedShape?.let { sh ->
                        Text("المختار: ${sh.label}")
                        Text("تحويل الشكل المحدد")
                        var sx by remember(sh) { mutableFloatStateOf(0f) }; var sy by remember(sh) { mutableFloatStateOf(0f) }; var sw by remember(sh) { mutableFloatStateOf(100f) }; var shh by remember(sh) { mutableFloatStateOf(100f) }; var sr by remember(sh) { mutableFloatStateOf(0f) }
                        var shapeWrapper by remember(sh) { mutableStateOf<JSONObject?>(null) }
                        fun applyShapeTransform() {
                            var wrapper=shapeWrapper
                            if(wrapper==null) {
                                wrapper=JSONObject().apply { put("ty","gr");put("nm",sh.label);put("it",JSONArray().put(sh.obj).put(JSONObject().apply { put("ty","tr");put("p",JSONObject().put("a",0).put("k",JSONArray(listOf(sx,sy,0))));put("a",JSONObject().put("a",0).put("k",JSONArray(listOf(0,0,0))));put("s",JSONObject().put("a",0).put("k",JSONArray(listOf(sw,shh,100))));put("r",JSONObject().put("a",0).put("k",sr));put("o",JSONObject().put("a",0).put("k",100)) }) ) }
                                if(sh.parent.optJSONObject(sh.index)===sh.obj) sh.parent.put(sh.index,wrapper)
                                shapeWrapper=wrapper
                            }
                            val items=wrapper.optJSONArray("it"); val tr=items?.optJSONObject(items.length()-1)
                            tr?.put("p",JSONObject().put("a",0).put("k",JSONArray(listOf(sx,sy,0))))
                            tr?.put("s",JSONObject().put("a",0).put("k",JSONArray(listOf(sw,shh,100))))
                            tr?.put("r",JSONObject().put("a",0).put("k",sr))
                            commit()
                        }
                        EditorSlider("الموقع X",sx,-300f,300f,"px") { sx=it;applyShapeTransform() }
                        EditorSlider("الموقع Y",sy,-300f,300f,"px") { sy=it;applyShapeTransform() }
                        EditorSlider("العرض W",sw,10f,400f,"%") { sw=it;applyShapeTransform() }
                        EditorSlider("الارتفاع H",shh,10f,400f,"%") { shh=it;applyShapeTransform() }
                        EditorSlider("التدوير",sr,-180f,180f,"°") { sr=it;applyShapeTransform() }
                        var pointsVisible by remember(sh) { mutableStateOf(false) }
                        OutlinedButton(onClick={pointsVisible=!pointsVisible}) { Text(if(pointsVisible) "إخفاء النقاط" else "تعديل النقاط") }
                        if(pointsVisible) {
                            val pointObjects=shapePointObjects(sh.obj)
                            val firstPoints=pointObjects.firstOrNull()?.optJSONArray("v")
                            if(firstPoints==null || firstPoints.length()==0) Text("ما فيه نقاط قابلة للتعديل في هذا الشكل")
                            else {
                                val base=remember(sh) { pointObjects.map { JSONObject(it.toString()) } }
                                val count=minOf(firstPoints.length(),200)
                                for(pointIndex in 0 until count) {
                                    key(pointIndex) {
                                        val initial=firstPoints.optJSONArray(pointIndex)
                                        var px by remember(sh,pointIndex) { mutableStateOf((initial?.optDouble(0)?:0.0).toInt().toString()) }
                                        var py by remember(sh,pointIndex) { mutableStateOf((initial?.optDouble(1)?:0.0).toInt().toString()) }
                                        Row(verticalAlignment=Alignment.CenterVertically) {
                                            Text("نقطة ${pointIndex+1}",Modifier.weight(0.8f))
                                            OutlinedTextField(px,{ px=it; val x=it.toDoubleOrNull(); val y=py.toDoubleOrNull(); if(x!=null&&y!=null) { pointObjects.forEachIndexed { frameIndex,obj ->
                                                val original=base.getOrNull(frameIndex)?.optJSONArray("v")?.optJSONArray(pointIndex)
                                                val dx=x-(original?.optDouble(0)?:x); val dy=y-(original?.optDouble(1)?:y)
                                                val vertices=obj.optJSONArray("v"); val old=vertices?.optJSONArray(pointIndex); if(old!=null) vertices.put(pointIndex,JSONArray(listOf(x,y)))
                                                listOf("i","o").forEach { tangent -> val arr=obj.optJSONArray(tangent); val p=arr?.optJSONArray(pointIndex); val bp=base.getOrNull(frameIndex)?.optJSONArray(tangent)?.optJSONArray(pointIndex); if(p!=null&&bp!=null) arr.put(pointIndex,JSONArray(listOf(bp.optDouble(0)+dx,bp.optDouble(1)+dy))) }
                                            }; commit() } },modifier=Modifier.weight(1f),label={Text("X")},singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number))
                                            OutlinedTextField(py,{ py=it; val x=px.toDoubleOrNull(); val y=it.toDoubleOrNull(); if(x!=null&&y!=null) { pointObjects.forEachIndexed { frameIndex,obj ->
                                                val original=base.getOrNull(frameIndex)?.optJSONArray("v")?.optJSONArray(pointIndex)
                                                val dx=x-(original?.optDouble(0)?:x); val dy=y-(original?.optDouble(1)?:y)
                                                val vertices=obj.optJSONArray("v"); if(vertices?.optJSONArray(pointIndex)!=null) vertices.put(pointIndex,JSONArray(listOf(x,y)))
                                                listOf("i","o").forEach { tangent -> val arr=obj.optJSONArray(tangent); val p=arr?.optJSONArray(pointIndex); val bp=base.getOrNull(frameIndex)?.optJSONArray(tangent)?.optJSONArray(pointIndex); if(p!=null&&bp!=null) arr.put(pointIndex,JSONArray(listOf(bp.optDouble(0)+dx,bp.optDouble(1)+dy))) }
                                            }; commit() } },modifier=Modifier.weight(1f),label={Text("Y")},singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number))
                                        }
                                    }
                                }
                                if(firstPoints.length()>count) Text("يتم عرض أول 200 نقطة فقط من ${firstPoints.length()}")
                            }
                        }
                    }
                }
                "text" -> item {
                    Text("طبقات النصوص",style=MaterialTheme.typography.titleMedium)
                    val layers=collectLayers(data).filter { it.obj.optInt("ty")==5 && it.obj.optJSONObject("t")!=null }
                    if(layers.isEmpty()) Text("ما فيه طبقات نص في هذا الملف")
                    layers.forEach { l -> TextButton(onClick={selectedText=l;textEdit=textValue(l.obj)}) { Text(l.label+" — "+textValue(l.obj).take(35)) } }
                    if(selectedText!=null) { OutlinedTextField(textEdit,{textEdit=it},label={Text("النص الجديد")},modifier=Modifier.fillMaxWidth()); Button(onClick={setTextValue(selectedText!!.obj,textEdit);commit()}) { Text("تحديث النص") } }
                }
                "images" -> item {
                    Text("الصور المضمنة",style=MaterialTheme.typography.titleMedium)
                    val assets=data.optJSONArray("assets") ?: JSONArray()
                    val imgs=(0 until assets.length()).mapNotNull { assets.optJSONObject(it) }.filter { it.has("p") }
                    if(imgs.isEmpty()) Text("ما فيه صور مدمجة في هذا الملف")
                    imgs.forEach { a -> TextButton(onClick={selectedImage=a.optString("id")}) { Text("${a.optString("id","صورة")}  ${a.optInt("w")}×${a.optInt("h")}") } }
                    Text("المحدد: ${selectedImage.ifBlank { "لا يوجد" }}")
                    Button(onClick={imagePicker.launch("image/*")}) { Icon(Icons.Default.Image,null);Text("اختر صورة من الجهاز") }
                    Text(pickedImageName)
                    Button(onClick={
                        val bytes=pickedImage; val a=imgs.firstOrNull { it.optString("id")==selectedImage }
                        if(bytes!=null && a!=null){ val mime=when(pickedImageName.substringAfterLast('.',"").lowercase()){ "jpg","jpeg"->"image/jpeg";"webp"->"image/webp";else->"image/png" }; a.put("p","data:$mime;base64,"+Base64.encodeToString(bytes,Base64.NO_WRAP)); val bitmap=BitmapFactory.decodeByteArray(bytes,0,bytes.size); if(bitmap!=null){a.put("w",bitmap.width);a.put("h",bitmap.height)}; commit(); status="تم استبدال الصورة" }
                        else status="اختر صورة وحدد أصلًا من القائمة"
                    }) { Text("استبدال الصورة") }
                }
            }
            item {
                Divider()
                Text("الطبقات",style=MaterialTheme.typography.titleMedium)
                val layers=collectLayers(data)
                layers.forEach { l -> Row(verticalAlignment=Alignment.CenterVertically) { Text(l.label,Modifier.weight(1f)); TextButton(onClick={selectedLayer=l; opacity=(l.obj.optJSONObject("ks")?.optJSONObject("o")?.optDouble("k",100.0)?:100.0).toFloat()}) { Text("تحديد") }; TextButton(onClick={l.obj.put("hd",!l.obj.optBoolean("hd"));commit()}) { Text(if(l.obj.optBoolean("hd")) "إظهار" else "إخفاء") }; TextButton(onClick={ val arr=data.optJSONArray("layers")!!; val idx=(0 until arr.length()).firstOrNull { arr.optJSONObject(it)===l.obj }; if(idx!=null){ val ind=l.obj.optInt("ind",-1); val n=JSONArray();for(i in 0 until arr.length()) if(i!=idx)n.put(arr.opt(i)); for(i in 0 until n.length()){ val child=n.optJSONObject(i) ?: continue; if(child.optInt("parent",-999)==ind) child.remove("parent") }; data.put("layers",n); if(selectedLayer?.obj===l.obj) selectedLayer=null; commit() } }) { Text("حذف") } } }
                selectedLayer?.let { l -> EditorSlider("شفافية المحددة",opacity,0f,100f,"%") { opacity=it; l.obj.optJSONObject("ks")?.put("o",JSONObject().put("a",0).put("k",it));commit() } }
                Divider()
                Text("المدة (الفريمات)",style=MaterialTheme.typography.titleMedium)
                Row(verticalAlignment=Alignment.CenterVertically) { OutlinedTextField(startFrame,{startFrame=it},label={Text("من")},modifier=Modifier.weight(1f),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number)); Spacer(Modifier.width(8.dp)); OutlinedTextField(endFrame,{endFrame=it},label={Text("إلى")},modifier=Modifier.weight(1f),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number)) }
                Button(onClick={ val s=startFrame.toIntOrNull();val e=endFrame.toIntOrNull(); if(s!=null&&e!=null&&s>=0&&e>s){data.put("ip",s);data.put("op",e);commit();status="تم تطبيق المدة"}else status="النهاية يجب أن تكون أكبر من البداية" }) { Text("تطبيق المدة") }
            }
        }
        if(status.isNotBlank()) Text(status,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.primary)
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            Button(onClick=onSaveOriginal,modifier=Modifier.weight(1f)) { Icon(Icons.Default.Save,null);Text("حفظ الأصلي") }
            OutlinedButton(onClick=onSaveCopy,modifier=Modifier.weight(1f)) { Text("حفظ كنسخة") }
        }
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick=onShare,modifier=Modifier.weight(1f)) { Icon(Icons.Default.Share,null);Text("مشاركة") }
            OutlinedButton(onClick=onChooseSave,modifier=Modifier.weight(1f)) { Icon(Icons.Default.Folder,null);Text("مجلد الحفظ") }
        }
    }
}

@Composable
private fun EditorSlider(label:String,value:Float,min:Float,max:Float,suffix:String,onValue:(Float)->Unit) {
    Column(verticalArrangement=Arrangement.spacedBy(0.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) { Text(label,Modifier.weight(1f)); Text("${value.toInt()}$suffix",style=MaterialTheme.typography.labelSmall) }
        Slider(value=value.coerceIn(min,max),onValueChange=onValue,valueRange=min..max)
    }
}
