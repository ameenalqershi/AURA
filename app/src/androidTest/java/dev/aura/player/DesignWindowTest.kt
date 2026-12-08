package dev.aura.player

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.min
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class DesignWindowTest {
    @Test fun wordmarkIsSharpInTheDisplayedWindow() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val context = instrument.targetContext
        val source = DesignSource(context.assets)
        val home = source.layer(source.catalog.screens.first())
        val title = home.descendants().first { it.id == "1:9" }
        val prefs = context.getSharedPreferences("gallery", 0)
        val alreadySeen = prefs.getBoolean("hintSeen", false)
        prefs.edit().putBoolean("hintSeen", true).commit()
        try {
            ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("node", home.id)).use { scenario ->
                val screen = Rect()
                scenario.onActivity { activity ->
                    val view = activity.window.decorView
                    val location = IntArray(2)
                    view.getLocationOnScreen(location)
                    screen.set(location[0], location[1], location[0] + view.width, location[1] + view.height)
                }
                val expected = Bitmap.createBitmap(screen.width(), screen.height(), Bitmap.Config.ARGB_8888)
                DesignRenderer(source.paths).draw(Canvas(expected), home, screen.width().toFloat(), screen.height().toFloat())
                val scale = min(screen.width() / home.width, screen.height() / home.height)
                val left = ((screen.width() - home.width * scale) / 2 + title.x * scale).roundToInt()
                val top = ((screen.height() - home.height * scale) / 2 + title.y * scale).roundToInt()
                val area = Rect(left, top, left + (title.width * scale).toInt(), top + (title.height * scale).toInt())
                val deadline = SystemClock.elapsedRealtime() + 60_000
                var similarity = 0.0
                while (SystemClock.elapsedRealtime() < deadline) {
                    val actual = instrument.uiAutomation.takeScreenshot() ?: continue
                    var shared = 0
                    var either = 0
                    for (y in area.top until area.bottom) for (x in area.left until area.right) {
                        val a = Color.red(actual.getPixel(screen.left + x, screen.top + y)) > 160
                        val b = Color.red(expected.getPixel(x, y)) > 160
                        if (a && b) shared++
                        if (a || b) either++
                    }
                    similarity = shared.toDouble() / either.coerceAtLeast(1)
                    if (similarity > .80) {
                        File(context.getExternalFilesDir(null), "window-home.png").outputStream().use {
                            actual.compress(Bitmap.CompressFormat.PNG, 100, it)
                        }
                        actual.recycle()
                        break
                    }
                    actual.recycle()
                    SystemClock.sleep(300)
                }
                expected.recycle()
                assertTrue("Displayed glyph overlap was $similarity", similarity > .80)
            }
        } finally {
            prefs.edit().putBoolean("hintSeen", alreadySeen).commit()
        }
    }
}
