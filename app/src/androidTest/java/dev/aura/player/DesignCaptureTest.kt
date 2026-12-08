package dev.aura.player

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class DesignCaptureTest {
    @Test fun renderEveryDesignAtSourceSize() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = DesignSource(context.assets)
        val renderer = DesignRenderer(source.paths)
        val catalog = source.catalog
        assertEquals(74, catalog.screens.size)
        assertEquals(88, catalog.entries.map { it.id }.toSet().size)
        val output = File(context.getExternalFilesDir(null), "visual-qa").apply { mkdirs() }
        val ids = mutableSetOf<String>()
        for (entry in catalog.entries) {
            val layer = source.layer(entry)
            ids.addAll(layer.descendants().map { it.id }.toList())
            val bitmap = Bitmap.createBitmap(layer.width.toInt(), layer.height.toInt(), Bitmap.Config.ARGB_8888)
            try {
                renderer.draw(Canvas(bitmap), layer, layer.width, layer.height)
                assertTrue(entry.id, bitmap.getPixel(bitmap.width / 2, bitmap.height / 2) != 0)
                File(output, entry.id.replace(':', '-') + ".png").outputStream().use {
                    assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            } finally {
                bitmap.recycle()
            }
        }
        assertEquals(4570, ids.size)
        assertEquals("الفيديو", source.layer(catalog.screens.last()).descendants().first { it.id == "3:2666" }.text)
    }
}
