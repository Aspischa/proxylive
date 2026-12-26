package com.genzo.vpn.ui.screens

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.genzo.vpn.ui.GenzoViewModel
import com.genzo.vpn.ui.components.GenzoCard
import com.genzo.vpn.ui.components.GenzoScreen

@Composable
fun AppsScreen(viewModel: GenzoViewModel) {
    val apps by viewModel.apps.collectAsState()
    val settings by viewModel.settings.collectAsState()
    GenzoScreen {
        Text("Приложения", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
        Text("Белый список: только отмеченные приложения идут через VPN. Чёрный список: отмеченные приложения обходят VPN.")
        Row {
            listOf("NONE" to "Все", "WHITE" to "Белый", "BLACK" to "Чёрный").forEach { (id, label) ->
                FilterChip(
                    selected = settings.appFilterMode == id,
                    onClick = { viewModel.updateSettings { it.copy(appFilterMode = id) } },
                    label = { Text(label) },
                )
                Spacer(Modifier.width(4.dp))
            }
        }
        Button(onClick = { viewModel.refreshApps() }) { Text("Обновить список приложений") }
        apps.forEach { app ->
            GenzoCard(app.label) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(app.packageName, modifier = Modifier.weight(1f))
                    Switch(checked = app.selected, onCheckedChange = { viewModel.setAppSelected(app.packageName, it) })
                }
            }
        }
        if (apps.isEmpty()) Text("Нажмите «Обновить список приложений».")
    }
}
