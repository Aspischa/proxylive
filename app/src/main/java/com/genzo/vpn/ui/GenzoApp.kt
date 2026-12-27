package com.genzo.vpn.ui

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.genzo.vpn.ui.screens.AppsScreen
import com.genzo.vpn.ui.screens.GithubDownloadScreen
import com.genzo.vpn.ui.screens.HomeScreen
import com.genzo.vpn.ui.screens.ServersScreen
import com.genzo.vpn.ui.screens.SettingsScreen
import com.genzo.vpn.ui.screens.SourcesScreen
import com.genzo.vpn.ui.theme.GenzoTheme

@Composable
fun GenzoApp(viewModel: GenzoViewModel = viewModel()) {
    val settings by viewModel.settings.collectAsState()
    val backgroundImage = rememberBackgroundImage(settings.backgroundImageUri)
    GenzoTheme(darkMode = settings.darkMode, backgroundImage = backgroundImage) {
        var tab by rememberSaveable { androidx.compose.runtime.mutableStateOf(0) }
        val snackbar = remember { SnackbarHostState() }
        val message by viewModel.message.collectAsState()
        val permissionIntent by viewModel.vpnPermissionIntent.collectAsState()
        val diagnostic by viewModel.diagnostic.collectAsState()
        val vpnLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            viewModel.onVpnPermissionResult(result.resultCode == Activity.RESULT_OK)
        }
        LaunchedEffect(permissionIntent) {
            permissionIntent?.let {
                vpnLauncher.launch(it)
                viewModel.consumeVpnPermissionIntent()
            }
        }
        LaunchedEffect(message) {
            message?.let {
                snackbar.showSnackbar(it)
                viewModel.clearMessage()
            }
        }
        diagnostic?.let { report ->
            val context = LocalContext.current
            AlertDialog(
                onDismissRequest = { viewModel.dismissDiagnostic() },
                title = { Text("Сбой приложения") },
                text = {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        Text(report.text, style = MaterialTheme.typography.bodySmall)
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        context.getSystemService(ClipboardManager::class.java)
                            ?.setPrimaryClip(ClipData.newPlainText("Genzo", report.text))
                    }) { Text("Копировать") }
                },
                dismissButton = {
                    TextButton(onClick = { viewModel.dismissDiagnostic() }) { Text("Закрыть") }
                },
            )
        }
        Scaffold(
            containerColor = Color.Transparent,
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                ScrollableTabRow(
                    selectedTabIndex = tab,
                    edgePadding = 0.dp,
                    modifier = Modifier.navigationBarsPadding(),
                ) {
                    val items = listOf(
                        Triple("Главная", Icons.Filled.Home, 0),
                        Triple("Серверы", Icons.Filled.Dns, 1),
                        Triple("Источники", Icons.Filled.CloudDownload, 2),
                        Triple("Скачать из GitHub", Icons.Filled.CloudDownload, 3),
                        Triple("Приложения", Icons.Filled.Apps, 4),
                        Triple("Настройки", Icons.Filled.Settings, 5),
                    )
                    items.forEach { (label, icon, index) ->
                        Tab(
                            selected = tab == index,
                            onClick = { tab = index },
                            icon = { Icon(icon, contentDescription = label) },
                            text = { Text(label) },
                        )
                    }
                }
            },
        ) { padding ->
            Box(modifier = Modifier.fillMaxSize().padding(padding)) {
                when (tab) {
                    0 -> HomeScreen(viewModel)
                    1 -> ServersScreen(viewModel)
                    2 -> SourcesScreen(viewModel)
                    3 -> GithubDownloadScreen(viewModel)
                    4 -> AppsScreen(viewModel)
                    else -> SettingsScreen(viewModel)
                }
            }
        }
    }
}
