package com.ipcamerarecovery.pro

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ipcamerarecovery.pro.ui.navigation.Screen
import com.ipcamerarecovery.pro.ui.screens.*
import com.ipcamerarecovery.pro.ui.theme.IPCameraRecoveryProTheme

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { IPCameraRecoveryProTheme { MainAppContent() } }
    }
}

@Composable
fun MainAppContent(model: AppViewModel = viewModel()) {
    var screen by rememberSaveable { mutableStateOf(Screen.SCAN) }
    val isArabic = LocalConfiguration.current.locales[0].language == "ar"

    Scaffold(
        bottomBar = {
            NavigationBar {
                for (item in Screen.values()) {
                    NavigationBarItem(
                        selected = screen == item,
                        onClick = { screen = item },
                        icon = { Icon(item.icon, contentDescription = null) },
                        label = { Text(stringResource(item.title), maxLines = 1) },
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (screen) {
                Screen.SCAN -> ScanScreen(model) {
                    model.host = it
                    model.extraction = null
                    screen = Screen.CAMERAS
                }
                Screen.CAMERAS -> CameraScreen(model)
                Screen.STORAGE -> StorageScreen(model, isArabic)
                Screen.DIAGNOSTICS -> DiagnosticsScreen()
                Screen.MORE -> MoreScreen(model, isArabic)
            }
        }
    }
}
