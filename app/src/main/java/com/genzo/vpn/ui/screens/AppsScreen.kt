package com.genzo.vpn.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.genzo.vpn.data.AppPermissionEntity
import com.genzo.vpn.ui.GenzoViewModel
import com.genzo.vpn.ui.components.GenzoCard
import com.genzo.vpn.ui.components.GenzoTextField
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun AppsScreen(viewModel: GenzoViewModel) {
    val apps by viewModel.apps.collectAsState()
    val settings by viewModel.settings.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    val normalizedQuery = query.trim().lowercase()
    val visibleApps = apps
        .filter { app ->
            normalizedQuery.isEmpty() ||
                app.label.lowercase().contains(normalizedQuery) ||
                app.packageName.lowercase().contains(normalizedQuery)
        }
        .sortedWith(
            compareByDescending<AppPermissionEntity> { if (it.selected) 1 else 0 }
                .thenBy { it.label.lowercase() }
                .thenBy { it.packageName },
        )

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Text(
                "Приложения",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                "Выбранные приложения закреплены сверху. Белый список пропускает только отмеченные приложения через VPN; чёрный список исключает отмеченные.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        item {
            GenzoTextField(
                value = query,
                onValueChange = { query = it },
                label = "Поиск по названию или package name",
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("NONE" to "Все", "WHITE" to "Белый", "BLACK" to "Чёрный").forEach { (id, label) ->
                    FilterChip(
                        selected = settings.appFilterMode == id,
                        onClick = { viewModel.updateSettings { it.copy(appFilterMode = id) } },
                        label = { Text(label) },
                    )
                }
            }
        }
        item {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(onClick = { viewModel.refreshApps() }) { Text("Обновить список") }
                if (query.isNotEmpty()) {
                    TextButton(onClick = { query = "" }) { Text("Очистить") }
                }
            }
            Text(
                "Найдено: ${visibleApps.size} из ${apps.size} · выбрано: ${apps.count { it.selected }}",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        items(visibleApps, key = { it.packageName }) { app ->
            GenzoCard(app.label.ifBlank { app.packageName }) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AppIcon(app.packageName)
                    Text(
                        text = app.packageName,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Switch(
                        checked = app.selected,
                        onCheckedChange = { selected -> viewModel.setAppSelected(app.packageName, selected) },
                    )
                }
            }
        }
        if (visibleApps.isEmpty()) {
            item {
                Text(
                    if (apps.isEmpty()) "Нажмите «Обновить список приложений»." else "По вашему запросу ничего не найдено.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun AppIcon(packageName: String) {
    val context = LocalContext.current
    val icon by produceState<ImageBitmap?>(initialValue = null, key1 = packageName) {
        value = withContext(Dispatchers.IO) {
            runCatching { loadAppIcon(context, packageName) }.getOrNull()
        }
    }
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surface),
        contentAlignment = Alignment.Center,
    ) {
        val bitmap = icon
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        } else {
            Icon(
                imageVector = Icons.Filled.Apps,
                contentDescription = null,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

private fun loadAppIcon(context: Context, packageName: String): ImageBitmap? {
    val manager = context.packageManager
    val info = manager.getApplicationInfo(packageName, 0)
    return drawableToBitmap(info.loadIcon(manager))
}

private fun drawableToBitmap(drawable: Drawable): ImageBitmap? = runCatching {
    val targetSize = 96
    val width = drawable.intrinsicWidth.takeIf { it > 0 } ?: targetSize
    val height = drawable.intrinsicHeight.takeIf { it > 0 } ?: targetSize
    val scale = targetSize.toFloat() / maxOf(width, height)
    val bitmap = Bitmap.createBitmap(
        (width * scale).toInt().coerceAtLeast(1),
        (height * scale).toInt().coerceAtLeast(1),
        Bitmap.Config.ARGB_8888,
    )
    val canvas = Canvas(bitmap)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    bitmap.asImageBitmap()
}.getOrNull()
