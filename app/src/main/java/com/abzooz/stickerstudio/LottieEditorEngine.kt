package com.abzooz.stickerstudio

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

data class EditorColorItem(val hex: String, val rgb: FloatArray)
data class EditorShapePath(val label: String, val pointCount: Int, val pathObj: JSONObject)
data class EditorTextLayer(val name: String, val text: String, val layerObj: JSONObject)
data class EditorImageAsset(val id: String, val w: Int, val h: Int, val dataUri: String, val assetObj: JSONObject)
data class EditorLayerInfo(val ind: Int, val name: String, val opacity: Int, val hidden: Boolean, val layerObj: JSONObject)

class LottieEditorEngine(initialJson: String) {
    private var root = JSONObject(initialJson)
    private var originalFr = root.optDouble("fr", 60.0)
    private val hidden = mutableSetOf<Int>()
    private val undoStack = ArrayDeque<Pair<String, Set<Int>>>()
    var sizePct = 100f; var posX = 0f; var posY = 0f; var rotateDeg = 0f; var speedMult = 1f
    var flipH = false; var flipV = false; var bgMode = "transparent"; var bgHex = "#000000"
    init { detect() }
    val canUndo: Boolean get() = undoStack.isNotEmpty()

    fun pushSnapshot() {
        undoStack.addLast(root.toString() to hidden.toSet())
        if (undoStack.size > 15) undoStack.removeFirst()
    }

    fun undo(): Boolean {
        if (undoStack.isEmpty()) return false
        val (j, h) = undoStack.removeLast()
        root = JSONObject(j); hidden.clear(); hidden.addAll(h); detect()
        return true
    }

    fun prepareJson(): String {
        val copy = JSONObject(clean(root).toString())
        val ls = copy.optJSONArray("layers") ?: return copy.toString()
        for (i in 0 until ls.length()) {
            val l = ls.optJSONObject(i) ?: continue
            if (hidden.contains(l.optInt("ind"))) {
                (l.optJSONObject("ks") ?: JSONObject().also { l.put("ks", it) }).put("o", JSONObject().put("a", 0).put("k", 0))
            }
        }
        return copy.toString()
    }

    private fun clean(o: Any?): Any? = when (o) {
        is JSONObject -> JSONObject().also { n -> o.keys().forEach { k -> if (!k.startsWith("_")) n.put(k, clean(o.get(k))) } }
        is JSONArray -> JSONArray().also { a -> for (i in 0 until o.length()) a.put(clean(o.get(i))) }
        else -> o
    }

    private fun detect() {
        sizePct = 100f; posX = 0f; posY = 0f; rotateDeg = 0f; speedMult = 1f; flipH = false; flipV = false; bgMode = "transparent"; bgHex = "#000000"
        val ls = root.optJSONArray("layers") ?: return
        for (i in 0 until ls.length()) {
            val l = ls.optJSONObject(i) ?: continue
            if (l.optString("nm") == "__editorRoot") {
                val ks = l.optJSONObject("ks")
                ks?.optJSONObject("s")?.optJSONArray("k")?.let { s ->
                    sizePct = abs(s.optDouble(0, 100.0)).toFloat().coerceIn(10f, 400f)
                    flipH = s.optDouble(0, 100.0) < 0
                    flipV = s.optDouble(1, 100.0) < 0
                }
                val p = ks?.optJSONObject("p")?.optJSONArray("k")
                val a = ks?.optJSONObject("a")?.optJSONArray("k")
                if (p != null && a != null) {
                    posX = (p.optDouble(0) - a.optDouble(0)).toFloat()
                    posY = (p.optDouble(1) - a.optDouble(1)).toFloat()
                }
                rotateDeg = ks?.optJSONObject("r")?.optDouble("k", 0.0)?.toFloat() ?: 0f
            }
            if (l.optString("nm") == "__editorBg") { bgMode = "color" }
        }
    }

    private fun maxInd(): Int {
        var m = 0
        val ls = root.optJSONArray("layers") ?: return 0
        for (i in 0 until ls.length()) m = maxOf(m, ls.optJSONObject(i)?.optInt("ind", 0) ?: 0)
        return m
    }

    fun applyGlobalControls() {
        val ls = root.optJSONArray("layers") ?: return
        var rw: JSONObject? = null
        for (i in 0 until ls.length()) { val l = ls.optJSONObject(i) ?: continue; if (l.optString("nm") == "__editorRoot") { rw = l; break } }
        val w = root.optDouble("w", 512.0); val h = root.optDouble("h", 512.0); val cx = w / 2; val cy = h / 2
        if (rw == null) {
            val ind = maxInd() + 1
            rw = JSONObject().put("ddd", 0).put("ind", ind).put("ty", 3).put("nm", "__editorRoot").put("sr", 1)
                .put("ks", JSONObject().put("o", JSONObject().put("a", 0).put("k", 100)))
                .put("ao", 0).put("ip", root.optDouble("ip", 0.0)).put("op", root.optDouble("op", 90.0)).put("st", 0)
            for (i in 0 until ls.length()) { val l = ls.optJSONObject(i) ?: continue; if (!l.has("parent") && l.optString("nm") != "__editorBg") l.put("parent", ind) }
            val na = JSONArray().put(rw); for (i in 0 until ls.length()) na.put(ls.get(i)); root.put("layers", na)
        }
        val ks = rw.getJSONObject("ks")
        ks.put("p", JSONObject().put("a", 0).put("k", JSONArray().put(cx + posX).put(cy + posY).put(0)))
        ks.put("a", JSONObject().put("a", 0).put("k", JSONArray().put(cx).put(cy).put(0)))
        ks.put("s", JSONObject().put("a", 0).put("k", JSONArray().put(sizePct * if (flipH) -1 else 1).put(sizePct * if (flipV) -1 else 1).put(100)))
        ks.put("r", JSONObject().put("a", 0).put("k", rotateDeg.toDouble()))
        root.put("fr", originalFr * speedMult)
        val filtered = JSONArray()
        val cur = root.getJSONArray("layers")
        for (i in 0 until cur.length()) { val l = cur.optJSONObject(i) ?: continue; if (l.optString("nm") != "__editorBg") filtered.put(l) }
        if (bgMode == "color") {
            val rgb = hexToRgb(bgHex)
            val bg = JSONObject().put("ddd", 0).put("ind", maxInd() + 1).put("ty", 4).put("nm", "__editorBg").put("sr", 1)
                .put("ks", JSONObject().put("o", JSONObject().put("a", 0).put("k", 100)).put("r", JSONObject().put("a", 0).put("k", 0))
                    .put("p", JSONObject().put("a", 0).put("k", JSONArray().put(cx).put(cy).put(0)))
                    .put("a", JSONObject().put("a", 0).put("k", JSONArray().put(0).put(0).put(0)))
                    .put("s", JSONObject().put("a", 0).put("k", JSONArray().put(100).put(100).put(100))))
                .put("shapes", JSONArray().put(JSONObject().put("ty", "gr").put("it", JSONArray()
                    .put(JSONObject().put("ty", "rc").put("p", JSONObject().put("a", 0).put("k", JSONArray().put(0).put(0))).put("s", JSONObject().put("a", 0).put("k", JSONArray().put(w).put(h))).put("r", JSONObject().put("a", 0).put("k", 0)))
                    .put(JSONObject().put("ty", "fl").put("c", JSONObject().put("a", 0).put("k", JSONArray().put(rgb[0]).put(rgb[1]).put(rgb[2]).put(1))).put("o", JSONObject().put("a", 0).put("k", 100)))
                    .put(JSONObject().put("ty", "tr").put("p", JSONObject().put("a", 0).put("k", JSONArray().put(0).put(0).put(0))).put("a", JSONObject().put("a", 0).put("k", JSONArray().put(0).put(0).put(0))).put("s", JSONObject().put("a", 0).put("k", JSONArray().put(100).put(100).put(100))).put("r", JSONObject().put("a", 0).put("k", 0)).put("o", JSONObject().put("a", 0).put("k", 100)))
                )))
                .put("ip", root.optDouble("ip", 0.0)).put("op", root.optDouble("op", 90.0)).put("st", 0).put("bm", 0)
            val out = JSONArray().put(bg); for (i in 0 until filtered.length()) out.put(filtered.get(i)); root.put("layers", out)
        } else root.put("layers", filtered)
    }

    fun resetGlobalControls() {
        pushSnapshot()
        sizePct = 100f; posX = 0f; posY = 0f; rotateDeg = 0f; speedMult = 1f; flipH = false; flipV = false; bgMode = "transparent"
        val ls = root.optJSONArray("layers") ?: return
        var rid = -1
        for (i in 0 until ls.length()) { val l = ls.optJSONObject(i) ?: continue; if (l.optString("nm") == "__editorRoot") rid = l.optInt("ind", -1) }
        val kept = JSONArray()
        for (i in 0 until ls.length()) {
            val l = ls.optJSONObject(i) ?: continue
            val nm = l.optString("nm")
            if (nm == "__editorRoot" || nm == "__editorBg") continue
            if (rid != -1 && l.optInt("parent", -999) == rid) l.remove("parent")
            kept.put(l)
        }
        root.put("layers", kept); root.put("fr", originalFr)
    }

    private fun extractColorArr(a: JSONArray?): JSONArray? {
        if (a == null || a.length() == 0) return null
        val first = a.opt(0)
        return if (first is JSONArray && first.length() >= 3) first else if (a.length() >= 3 && first is Number) a else null
    }

    fun collectColors(): List<EditorColorItem> {
        val m = LinkedHashMap<String, EditorColorItem>()
        fun add(a: JSONArray?) {
            val c = extractColorArr(a) ?: return
            val rgb = floatArrayOf(c.optDouble(0, -1.0).toFloat(), c.optDouble(1, -1.0).toFloat(), c.optDouble(2, -1.0).toFloat())
            if (rgb.any { it < 0f || it > 1.01f }) return
            val h = rgbToHex(rgb); if (!m.containsKey(h)) m[h] = EditorColorItem(h, rgb)
        }
        fun walk(n: Any?, pk: String?) {
            when (n) {
                is JSONArray -> for (i in 0 until n.length()) walk(n.opt(i), pk)
                is JSONObject -> {
                    if (pk == "c" && n.has("a") && n.opt("k") is JSONArray) {
                        val k = n.getJSONArray("k")
                        if (n.optInt("a") == 0) add(k) else for (i in 0 until k.length()) {
                            val kf = k.optJSONObject(i) ?: continue; add(kf.optJSONArray("s")); add(kf.optJSONArray("e"))
                        }
                    }
                    n.keys().forEach { k -> walk(n.opt(k), k) }
                }
            }
        }
        walk(root, null); return m.values.sortedBy { it.hex }
    }

    fun replaceColor(old: FloatArray, nw: FloatArray, alpha: Float): Int {
        pushSnapshot(); var cnt = 0
        fun set(a: JSONArray?) {
            val c = extractColorArr(a) ?: return
            if (abs(c.optDouble(0) - old[0]) < 0.01 && abs(c.optDouble(1) - old[1]) < 0.01 && abs(c.optDouble(2) - old[2]) < 0.01) {
                c.put(0, nw[0].toDouble()); c.put(1, nw[1].toDouble()); c.put(2, nw[2].toDouble())
                if (c.length() >= 4) c.put(3, alpha.toDouble())
                cnt++
            }
        }
        fun walk(n: Any?, pk: String?) {
            when (n) {
                is JSONArray -> for (i in 0 until n.length()) walk(n.opt(i), pk)
                is JSONObject -> {
                    if (pk == "c" && n.has("a") && n.opt("k") is JSONArray) {
                        val k = n.getJSONArray("k")
                        if (n.optInt("a") == 0) set(k) else for (i in 0 until k.length()) {
                            val kf = k.optJSONObject(i) ?: continue; set(kf.optJSONArray("s")); set(kf.optJSONArray("e"))
                        }
                    }
                    n.keys().forEach { k -> walk(n.opt(k), k) }
                }
            }
        }
        walk(root, null); return cnt
    }

    fun collectShapePaths(): List<EditorShapePath> {
        val out = mutableListOf<EditorShapePath>()
        fun walk(arr: JSONArray?) {
            if (arr == null) return
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optString("ty") == "gr") {
                    val items = o.optJSONArray("it") ?: continue
                    for (j in 0 until items.length()) {
                        val s = items.optJSONObject(j) ?: continue
                        if (s.optString("ty") == "sh") {
                            out.add(EditorShapePath(s.optString("nm").ifBlank { "Path \${out.size + 1}" }, shapeObj(s)?.optJSONArray("v")?.length() ?: 0, s))
                        }
                    }
                    walk(items)
                }
            }
        }
        val ls = root.optJSONArray("layers") ?: return out
        for (i in 0 until ls.length()) { val l = ls.optJSONObject(i) ?: continue; if (l.optInt("ty") == 4) walk(l.optJSONArray("shapes")) }
        return out
    }

    private fun shapeObj(sh: JSONObject): JSONObject? {
        val ks = sh.optJSONObject("ks") ?: return null
        return if (ks.optInt("a") == 0) (ks.opt("k") as? JSONObject) ?: (ks.opt("k") as? JSONArray)?.optJSONObject(0)
        else ks.optJSONArray("k")?.optJSONObject(0)?.optJSONArray("s")?.optJSONObject(0)
    }

    fun getShapePoints(sh: JSONObject): List<Pair<Float, Float>> {
        val v = shapeObj(sh)?.optJSONArray("v") ?: return emptyList()
        return (0 until minOf(v.length(), 150)).mapNotNull { i -> v.optJSONArray(i)?.let { it.optDouble(0).toFloat() to it.optDouble(1).toFloat() } }
    }

    fun updateShapePoint(sh: JSONObject, idx: Int, x: Float, y: Float) {
        fun upd(so: JSONObject?) {
            val pt = so?.optJSONArray("v")?.optJSONArray(idx) ?: return
            val dx = x - pt.optDouble(0); val dy = y - pt.optDouble(1)
            pt.put(0, x.toDouble()); pt.put(1, y.toDouble())
            listOf("i", "o").forEach { k -> so.optJSONArray(k)?.optJSONArray(idx)?.let { it.put(0, it.optDouble(0) + dx); it.put(1, it.optDouble(1) + dy) } }
        }
        val ks = sh.optJSONObject("ks") ?: return
        if (ks.optInt("a") == 0) upd(shapeObj(sh))
        else ks.optJSONArray("k")?.let { arr -> for (i in 0 until arr.length()) upd(arr.optJSONObject(i)?.optJSONArray("s")?.optJSONObject(0)) }
    }

    fun collectTextLayers(): List<EditorTextLayer> {
        val out = mutableListOf<EditorTextLayer>()
        val ls = root.optJSONArray("layers") ?: return out
        for (i in 0 until ls.length()) {
            val l = ls.optJSONObject(i) ?: continue
            if (l.optInt("ty") == 5) {
                val d = l.optJSONObject("t")?.optJSONObject("d")
                val k = d?.optJSONArray("k")
                val txt = if (d?.optInt("a") == 0) k?.optJSONObject(0)?.optJSONObject("s")?.optString("t", "")
                else k?.optJSONObject(0)?.optJSONArray("s")?.optJSONObject(0)?.optString("t", "")
                out.add(EditorTextLayer(l.optString("nm").ifBlank { "نص \${out.size + 1}" }, txt ?: "", l))
            }
        }
        return out
    }

    fun setLayerText(l: JSONObject, txt: String) {
        pushSnapshot()
        val d = l.optJSONObject("t")?.optJSONObject("d") ?: return
        val k = d.optJSONArray("k") ?: return
        if (d.optInt("a") == 0) k.optJSONObject(0)?.optJSONObject("s")?.put("t", txt)
        else for (i in 0 until k.length()) k.optJSONObject(i)?.optJSONArray("s")?.optJSONObject(0)?.put("t", txt)
    }

    fun collectImageAssets(): List<EditorImageAsset> {
        val out = mutableListOf<EditorImageAsset>()
        val a = root.optJSONArray("assets") ?: return out
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val p = o.optString("p", "")
            if (p.isNotEmpty()) out.add(EditorImageAsset(o.optString("id", "img"), o.optInt("w"), o.optInt("h"), p, o))
        }
        return out
    }

    fun replaceImageAsset(a: JSONObject, dataUri: String, w: Int, h: Int) {
        pushSnapshot(); a.put("p", dataUri).put("u", "").put("e", 1)
        if (w > 0) a.put("w", w); if (h > 0) a.put("h", h)
    }

    fun collectEditableLayers(): List<EditorLayerInfo> {
        val out = mutableListOf<EditorLayerInfo>()
        val ls = root.optJSONArray("layers") ?: return out
        for (i in 0 until ls.length()) {
            val l = ls.optJSONObject(i) ?: continue
            val nm = l.optString("nm")
            if (l.optInt("ty") == 3 || nm == "__editorBg" || nm == "__editorRoot") continue
            val ind = l.optInt("ind", i); val h = hidden.contains(ind)
            out.add(EditorLayerInfo(ind, nm.ifBlank { "Layer $ind" }, if (h) 0 else getLayerOpacity(l), h, l))
        }
        return out
    }

    fun toggleLayerHidden(ind: Int) { pushSnapshot(); if (!hidden.add(ind)) hidden.remove(ind) }

    fun getLayerOpacity(l: JSONObject): Int {
        val o = l.optJSONObject("ks")?.optJSONObject("o") ?: return 100
        return if (o.optInt("a") == 0) o.optDouble("k", 100.0).roundToInt()
        else o.optJSONArray("k")?.optJSONObject(0)?.optJSONArray("s")?.optDouble(0, 100.0)?.roundToInt() ?: 100
    }

    fun setLayerOpacity(l: JSONObject, pct: Int) {
        hidden.remove(l.optInt("ind", -1))
        (l.optJSONObject("ks") ?: JSONObject().also { l.put("ks", it) }).put("o", JSONObject().put("a", 0).put("k", pct.coerceIn(0, 100)))
    }

    fun deleteLayer(l: JSONObject) {
        pushSnapshot()
        val ind = l.optInt("ind", -999); hidden.remove(ind)
        val ls = root.optJSONArray("layers") ?: return; val kept = JSONArray()
        for (i in 0 until ls.length()) {
            val x = ls.optJSONObject(i) ?: continue
            if (x === l) continue
            if (x.optInt("parent", -888) == ind) x.remove("parent")
            kept.put(x)
        }
        root.put("layers", kept)
    }

    fun getStartFrame() = root.optDouble("ip", 0.0).roundToInt()
    fun getEndFrame() = root.optDouble("op", 90.0).roundToInt()

    fun applyDuration(ip: Int, op: Int) {
        pushSnapshot(); root.put("ip", ip).put("op", op)
        val ls = root.optJSONArray("layers") ?: return
        for (i in 0 until ls.length()) {
            val l = ls.optJSONObject(i) ?: continue
            val nm = l.optString("nm")
            if (nm == "__editorRoot" || nm == "__editorBg") { l.put("ip", ip); l.put("op", op) }
        }
    }

    companion object {
        fun rgbToHex(rgb: FloatArray) = String.format(
            Locale.US, "#%02X%02X%02X",
            (rgb[0].coerceIn(0f, 1f) * 255).roundToInt(),
            (rgb[1].coerceIn(0f, 1f) * 255).roundToInt(),
            (rgb[2].coerceIn(0f, 1f) * 255).roundToInt()
        )

        fun hexToRgb(hex: String): FloatArray {
            var h = hex.trim().removePrefix("#")
            if (h.length == 3) h = "\${h[0]}\${h[0]}\${h[1]}\${h[1]}\${h[2]}\${h[2]}"
            val v = h.toLongOrNull(16) ?: 0L
            return floatArrayOf(((v shr 16) and 255) / 255f, ((v shr 8) and 255) / 255f, (v and 255) / 255f)
        }
    }
}