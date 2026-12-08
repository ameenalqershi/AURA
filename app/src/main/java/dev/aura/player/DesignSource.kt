package dev.aura.player

import android.content.res.AssetManager
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Path
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

internal data class Entry(val id: String, val groupId: String, val title: String, val section: String)

internal class Catalog(val screens: List<Entry>, val references: List<Entry>) {
    val entries = screens + references

    companion object {
        fun load(assets: AssetManager): Catalog {
            val root = assets.json("catalog.json")
            val screens = mutableListOf<Entry>()
            val references = mutableListOf<Entry>()
            root.getJSONArray("sections").objects().forEach { group ->
                val groupId = group.getString("id")
                val label = group.getString("name_ar")
                for (item in group.getJSONArray("items").objects()) {
                    screens += Entry(item.getString("id"), groupId, item.getString("title"), label)
                }
                references += Entry(groupId, groupId, label, "لوحات الأقسام")
            }
            for (item in root.getJSONArray("components").objects()) {
                val id = item.getString("id")
                references += Entry(id, id, item.getString("name"), "عينات التصميم والمكوّنات")
            }
            return Catalog(screens, references)
        }
    }
}

private fun AssetManager.json(file: String): JSONObject =
    open("figma/$file").bufferedReader().use { JSONObject(it.readText()) }

private fun JSONArray.objects(): List<JSONObject> = List(length()) { getJSONObject(it) }
private fun JSONObject.number(key: String) = getDouble(key).toFloat()

internal data class Glyph(val path: Int, val x: Float, val y: Float, val size: Float)
internal data class Geometry(val color: Int?, val paths: IntArray)

internal class Layer(json: JSONObject) {
    val id: String = json.getString("id")
    val name: String = json.getString("name")
    val type: String = json.getString("type")
    val visible = json.getBoolean("visible")
    val width = json.getJSONObject("size").number("x")
    val height = json.getJSONObject("size").number("y")
    private val transform = json.getJSONObject("transform")
    val x = transform.number("m02")
    val y = transform.number("m12")
    val matrix = Matrix().apply {
        setValues(floatArrayOf(transform.number("m00"), transform.number("m01"), x,
            transform.number("m10"), transform.number("m11"), y, 0f, 0f, 1f))
    }
    val clipsChildren = json.has("frameMaskDisabled") && !json.getBoolean("frameMaskDisabled")
    val fill = geometry(json, "fill")
    val stroke = geometry(json, "stroke")
    val strokeWidth = json.optDouble("strokeWeight", 0.0)
    val text: String? = json.optJSONObject("textData")?.getString("characters")
    val font: String? = json.optJSONObject("fontName")?.let { it.getString("family") + " " + it.getString("style") }
    val fontSize = json.optDouble("fontSize", 0.0)
    val glyphs: List<Glyph> = json.optJSONObject("derivedTextData")?.getJSONArray("glyphs")?.let { glyphs ->
        List(glyphs.length()) { i ->
            val g = glyphs.getJSONArray(i)
            Glyph(g.getInt(0), g.getDouble(1).toFloat(), g.getDouble(2).toFloat(), g.getDouble(3).toFloat())
        }
    } ?: emptyList()
    val children: List<Layer> = json.optJSONArray("children")?.objects()?.map(::Layer) ?: emptyList()

    fun descendants(): Sequence<Layer> = sequence {
        yield(this@Layer)
        for (child in children) yieldAll(child.descendants())
    }

    private fun geometry(node: JSONObject, kind: String): Geometry {
        val source = node.optJSONArray(kind + "Paints")?.objects()?.firstOrNull { it.getBoolean("visible") }
        val color = source?.let {
            val rgba = it.getJSONObject("color")
            fun channel(key: String) = (rgba.getDouble(key) * 255).roundToInt().coerceIn(0, 255)
            Color.argb((rgba.getDouble("a") * it.getDouble("opacity") * 255).roundToInt(),
                channel("r"), channel("g"), channel("b"))
        }
        val geometry = node.optJSONArray(kind + "Geometry")
        val paths = IntArray(geometry?.length() ?: 0) { geometry!!.getJSONObject(it).getInt("commandsBlob") }
        return Geometry(color, paths)
    }
}

internal class DesignSource(private val assets: AssetManager) {
    val catalog = Catalog.load(assets)
    val paths: List<Path> = assets.open("figma/paths.bin").use {
        val bank = ByteBuffer.wrap(it.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        val magic = ByteArray(4).also { bank.get(it) }
        require(magic.decodeToString() == "AUR1")
        List(bank.int) { readPath(bank) }.also { require(!bank.hasRemaining()) }
    }
    private val groups = android.util.LruCache<String, Map<String, Layer>>(3)

    @Synchronized fun layer(entry: Entry): Layer {
        val index = groups.get(entry.groupId) ?: run {
            val root = Layer(assets.json("group-" + entry.groupId.replace(':', '-') + ".json"))
            root.descendants().associateBy { it.id }.also { groups.put(entry.groupId, it) }
        }
        return index.getValue(entry.id)
    }

    private fun readPath(bank: ByteBuffer): Path {
        val size = bank.int
        require(size in 0..bank.remaining())
        val end = bank.position() + size
        val path = Path()
        while (bank.position() < end) {
            when (bank.get().toInt()) {
                0 -> path.close()
                1 -> path.moveTo(bank.float, bank.float)
                2 -> path.lineTo(bank.float, bank.float)
                3 -> path.quadTo(bank.float, bank.float, bank.float, bank.float)
                4 -> path.cubicTo(bank.float, bank.float, bank.float, bank.float, bank.float, bank.float)
                else -> error("Unknown Figma path command")
            }
        }
        require(bank.position() == end)
        return path
    }
}
