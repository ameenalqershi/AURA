package dev.aura.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import java.util.Locale

@Composable
internal fun CatalogPanel(catalog: Catalog, current: Entry, select: (String) -> Unit, inspect: () -> Unit, close: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val grouped = remember(catalog, query) {
        catalog.entries.filter { (it.title + " " + it.section + " " + it.id).contains(query.trim(), ignoreCase = true) }
            .groupBy { it.section }
    }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = close) { Text("عودة إلى التصميم") }
                    TextButton(onClick = inspect) { Text("طبقات الشاشة") }
                }
                Text("فهرس التصميم", style = MaterialTheme.typography.headlineSmall)
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    label = { Text("ابحث برقم الشاشة أو اسمها") }, singleLine = true)
                LazyColumn {
                    for ((section, entries) in grouped) {
                        item(key = "section-$section") {
                            Text(section, Modifier.padding(vertical = 10.dp), color = MaterialTheme.colorScheme.primary)
                        }
                        items(entries, key = { it.id }) { e ->
                            ListItem(modifier = Modifier.clickable { select(e.id) },
                                headlineContent = { Text(e.title) },
                                trailingContent = { if (e.id == current.id) Text("معروضة") })
                        }
                    }
                    if (grouped.isEmpty()) item { Text("لا توجد شاشات مطابقة.") }
                }
            }
        }
    }
}

private fun number(value: Float): String =
    if (value == value.toInt().toFloat()) value.toInt().toString() else value.toString()

private fun hex(color: Int) = String.format(Locale.ROOT, "#%06X", color and 0xffffff)

@Composable
internal fun LayerPanel(root: Layer, back: () -> Unit) {
    var query by rememberSaveable(root.id) { mutableStateOf("") }
    val matches = remember(root, query) {
        root.descendants().filter { layer ->
            sequenceOf(layer.id, layer.name, layer.type, layer.text.orEmpty()).any { it.contains(query.trim(), true) }
        }.toList()
    }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.padding(horizontal = 16.dp)) {
                TextButton(onClick = back) { Text("عودة إلى الفهرس") }
                Text("طبقات " + root.name, style = MaterialTheme.typography.titleLarge)
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    label = { Text("ابحث باسم الطبقة أو معرّفها") }, singleLine = true)
                LazyColumn {
                    items(matches, key = { it.id }) { layer ->
                        val details = buildList {
                            add(layer.type + " · " + layer.id)
                            add("${number(layer.width)} × ${number(layer.height)}   (x ${number(layer.x)}, y ${number(layer.y)})")
                            layer.fill.color?.let { add("تعبئة " + hex(it)) }
                            layer.stroke.color?.let { add("حدّ " + hex(it) + " · " + number(layer.strokeWidth.toFloat())) }
                            layer.font?.let { add(it + " · " + number(layer.fontSize.toFloat())) }
                            layer.text?.takeIf { it.isNotEmpty() && it != layer.name }?.let { add(it) }
                        }
                        ListItem(headlineContent = { Text(layer.name) },
                            supportingContent = { Text(details.joinToString("\n")) })
                        HorizontalDivider()
                    }
                    if (matches.isEmpty()) item { Text("لا توجد طبقات مطابقة.") }
                }
            }
        }
    }
}
