package com.ipcamerarecovery.pro

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ipcamerarecovery.pro.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.Inet4Address

class AppViewModel(app: Application) : AndroidViewModel(app) {
    val history = History(app)

    var targets by mutableStateOf(localSubnet(app))
    var scanning by mutableStateOf(false)
    var discovering by mutableStateOf(true)
    var done by mutableStateOf(0)
    var total by mutableStateOf(0)
    var hosts by mutableStateOf<List<Host>?>(null)
    var scanError by mutableStateOf("")
    private var control: Control? = null

    // camera credentials live in memory only: never saved, logged or backed up
    var host by mutableStateOf("")
    var httpPort by mutableStateOf("80")
    var user by mutableStateOf("admin")
    var password by mutableStateOf("")
    var extracting by mutableStateOf(false)
    var extraction by mutableStateOf<Extraction?>(null)
    var information by mutableStateOf<Map<String, String>>(emptyMap())
    var cameraError by mutableStateOf("")
    var checkedHost = ""

    val cameraGroups = mutableStateListOf(CameraGroup())

    fun startScan(mode: ScanMode, custom: String) {
        if (scanning) return
        val active = Control()
        control = active
        scanning = true
        discovering = true
        done = 0
        total = 0
        hosts = null
        scanError = ""
        viewModelScope.launch(Dispatchers.IO) {
            val lock = (getApplication<Application>().getSystemService(Context.WIFI_SERVICE) as WifiManager)
                .createMulticastLock("ipcam")
            try {
                val addresses = Scope.parseTargets(targets)
                val ports = Ports.forMode(mode, custom)
                lock.acquire()
                val known = HashMap<String, String>()
                if (addresses.size > 1) {
                    for (find in listOf({ Discovery.sadp() }, { Discovery.onvif() })) {
                        runCatching(find).getOrDefault(emptyList())
                            .filter { it.ip in addresses }
                            .forEach { known[it.ip] = it.types }
                    }
                }
                var discoveryFinished = false
                var last = 0L
                val result = Scanner.scan(addresses, ports, mode == ScanMode.UDP, active, known) { d, t ->
                    val now = System.currentTimeMillis()
                    if (d == t || now - last > 200) {
                        last = now
                        done = d
                        total = t
                        discovering = !discoveryFinished
                    }
                    if (d == t) discoveryFinished = true
                }
                withContext(Dispatchers.Main) { hosts = result }
                if (!active.cancelled) history.save(addresses.size.toString() + " / " + mode.name, result)
            } catch (e: Exception) {
                scanError = e.message ?: e.javaClass.simpleName
            } finally {
                if (lock.isHeld) lock.release()
                scanning = false
            }
        }
    }

    fun stopScan() {
        control?.cancelled = true
    }

    fun extract() {
        if (extracting) return
        extracting = true
        extraction = null
        cameraError = ""
        information = emptyMap()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val address = Scope.resolve(host)
                checkedHost = address
                val result = Extractor.extract(address, httpPort.toIntOrNull() ?: 80, user, password)
                information = result.information
                extraction = result
            } catch (e: Exception) {
                cameraError = e.message ?: e.javaClass.simpleName
            } finally {
                extracting = false
            }
        }
    }

    /** PTZ calls. Movement only happens on an explicit button press. */
    fun ptz(onError: (String) -> Unit = {}, action: (OnvifClient) -> Unit) {
        val port = extraction?.onvifPort ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                action(OnvifClient(checkedHost, port, user, password).connect())
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { onError(e.message.orEmpty()) }
            }
        }
    }

    override fun onCleared() = stopScan()

    private fun localSubnet(context: Context): String {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val address = manager.getLinkProperties(manager.activeNetwork)?.linkAddresses
            ?.firstOrNull { it.address is Inet4Address }?.address?.hostAddress
        return address?.substringBeforeLast('.')?.plus(".0/24") ?: "192.168.1.0/24"
    }
}
