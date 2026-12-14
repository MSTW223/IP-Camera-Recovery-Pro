package com.ipcamerarecovery.pro.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.ui.graphics.vector.ImageVector
import com.ipcamerarecovery.pro.R

enum class Screen(val title: Int, val icon: ImageVector) {
    SCAN(R.string.nav_scan, Icons.Default.Search),
    CAMERAS(R.string.nav_cameras, Icons.Default.Videocam),
    STORAGE(R.string.nav_storage, Icons.Default.Storage),
    DIAGNOSTICS(R.string.nav_diagnostics, Icons.Default.NetworkCheck),
    MORE(R.string.nav_more, Icons.Default.Menu),
}
