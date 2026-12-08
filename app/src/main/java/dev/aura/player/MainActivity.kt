package dev.aura.player

import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

private val background = Color(0xFF0C0D16)

class MainActivity : ComponentActivity() {
    private var openCount by mutableIntStateOf(0)
    private var initialId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        initialId = intent.getStringExtra("node")
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFFA995FF))) {
                var source by remember { mutableStateOf<DesignSource?>(null) }
                var loadError by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    try { source = withContext(Dispatchers.IO) { DesignSource(assets) } }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { android.util.Log.e("AuraDesign", "Design assets", e); loadError = true }
                }
                Box(Modifier.fillMaxSize().background(background), contentAlignment = Alignment.Center) {
                    val loaded = source
                    when {
                        loadError -> Text("تعذّر فتح بيانات التصميم في هذه النسخة.", Modifier.padding(24.dp), color = Color.White)
                        loaded == null -> CircularProgressIndicator()
                        else -> key(openCount) { Gallery(loaded) }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        initialId = intent.getStringExtra("node")
        openCount++
    }

    @Composable
    private fun Gallery(source: DesignSource) {
        val catalog = source.catalog
        val entries = catalog.entries
        var selected by rememberSaveable { mutableStateOf(initialId ?: entries.first().id) }
        var panel by rememberSaveable { mutableStateOf("design") }
        val entry = entries.firstOrNull { it.id == selected } ?: entries.first()
        val renderer = remember(source) { DesignRenderer(source.paths) }
        var layer by remember(entry.id) { mutableStateOf<Layer?>(null) }
        var failed by remember(entry.id) { mutableStateOf(false) }
        LaunchedEffect(entry.id) {
            try { layer = withContext(Dispatchers.IO) { source.layer(entry) } }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { android.util.Log.e("AuraDesign", entry.id, e); failed = true }
        }
        LaunchedEffect(Unit) {
            val prefs = getSharedPreferences("gallery", MODE_PRIVATE)
            if (!prefs.getBoolean("hintSeen", false)) {
                Toast.makeText(this@MainActivity, "اضغط مطولًا لفتح فهرس الشاشات والطبقات، أو اسحب للتنقّل.", Toast.LENGTH_LONG).show()
                prefs.edit().putBoolean("hintSeen", true).apply()
            }
        }
        LaunchedEffect(entry.id, layer, panel) {
            val current = layer ?: return@LaunchedEffect
            val orientation = when {
                panel != "design" || resources.configuration.smallestScreenWidthDp >= 600 -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                current.width > current.height -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            }
            if (requestedOrientation != orientation) requestedOrientation = orientation
        }
        fun select(id: String) { selected = id; panel = "design" }
        fun step(delta: Int): Boolean {
            val next = entries.getOrNull(entries.indexOf(entry) + delta) ?: return false
            select(next.id)
            return true
        }
        BackHandler(panel != "design" || entry != entries.first()) {
            when (panel) {
                "layers" -> panel = "index"
                "index" -> panel = "design"
                else -> select(entries.first().id)
            }
        }
        when (panel) {
            "index" -> CatalogPanel(catalog, entry, ::select, { panel = "layers" }, { panel = "design" })
            "layers" -> layer?.let { LayerPanel(it) { panel = "index" } }
            else -> {
                val root = layer
                when {
                    failed -> Text("تعذّر فتح طبقات هذا العنصر.", color = Color.White)
                    root == null -> CircularProgressIndicator()
                    else -> Box(Modifier.fillMaxSize()
                        .semantics {
                            contentDescription = entry.title + " · " + entry.id
                            customActions = listOf(
                                CustomAccessibilityAction("فهرس الشاشات") { panel = "index"; true },
                                CustomAccessibilityAction("طبقات العنصر") { panel = "layers"; true },
                                CustomAccessibilityAction("التالي") { step(1) },
                                CustomAccessibilityAction("السابق") { step(-1) }
                            )
                        }
                        .pointerInput(entry.id) {
                            detectTapGestures(
                                onLongPress = { panel = "index" },
                                onTap = { p ->
                                    when (val dest = root.previewTarget(p.x, p.y, size.width, size.height)) {
                                        null -> Unit
                                        "index" -> panel = "index"
                                        else -> select(dest)
                                    }
                                }
                            )
                        }
                        .pointerInput(entry.id) {
                            var distance = 0f
                            detectHorizontalDragGestures(
                                onDragStart = { distance = 0f },
                                onDragEnd = { if (abs(distance) > 48.dp.toPx()) step(if (distance < 0) 1 else -1) },
                                onHorizontalDrag = { change, amount -> change.consume(); distance += amount }
                            )
                        }
                        .drawWithCache {
                            // Rasterize native paths at the final device resolution. This keeps
                            // text and thin strokes consistent across Android hardware backends.
                            val surface = ImageBitmap(size.width.roundToInt().coerceAtLeast(1),
                                size.height.roundToInt().coerceAtLeast(1))
                            val canvas = androidx.compose.ui.graphics.Canvas(surface).nativeCanvas
                            renderer.draw(canvas, root, size.width, size.height)
                            onDrawBehind { drawImage(surface) }
                        })
                }
            }
        }
    }
}
