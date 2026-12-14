package com.ipcamerarecovery.pro

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ipcamerarecovery.pro.core.DeviceSort
import com.ipcamerarecovery.pro.core.DeviceType

/** Search, filter and order of the results; kept while the device page is open. */
class ResultFilter {
    var query by mutableStateOf("")
    var type by mutableStateOf<DeviceType?>(null)
    var knownOnly by mutableStateOf(false)
    var sort by mutableStateOf(DeviceSort.IP)
}
