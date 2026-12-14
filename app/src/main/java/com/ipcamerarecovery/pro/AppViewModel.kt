package com.ipcamerarecovery.pro

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ipcamerarecovery.pro.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.util.concurrent.ConcurrentHashMap

class AppViewModel(app: Application) : AndroidViewModel(app) {
    val history = History(app)

    private val store = DeviceStore(app)
    var targets by mutableStateOf(localNetwork(app)?.defaultTargets().orEmpty())
    var scanning by mutableStateOf(false)
    var discovering by mutableStateOf(true)
    var done by mutableStateOf(0)
    var total by mutableStateOf(0)
    var identifying by mutableStateOf(false)
    var devices by mutableStateOf<List<Device>?>(null)
    val filter = ResultFilter()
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

    fun startScan(mode: ScanMode, custom: String, identify: Boolean) {
        if (scanning) return
        val active = Control()
        control = active
        scanning = true
        discovering = true
        identifying = false
        done = 0
        total = 0
        devices = null
        scanError = ""
        viewModelScope.launch(Dispatchers.IO) {
            val lock = (getApplication<Application>().getSystemService(Context.WIFI_SERVICE) as WifiManager)
                .createMulticastLock("ipcam")
            try {
                val addresses = Scope.parseTargets(targets)
                val wanted = addresses.toSet()
                val ports = Ports.forMode(mode, custom)
                val network = localNetwork(getApplication())
                val networkKey = network?.subnet ?: "unknown"
                val firstSeen = store.firstSeen(networkKey)
                lock.acquire()

                val clues = ConcurrentHashMap<String, Clues>()
                fun add(ip: String, found: Clues) {
                    clues.merge(ip, found) { old, new -> old + new }
                }
                val onvifTypes = ConcurrentHashMap<String, String>()
                // what devices announce about themselves, asked all at once
                coroutineScope {
                    listOf(
                        async {
                            runCatching { Discovery.sadp() }.getOrDefault(emptyList()).filter { it.ip in wanted }.forEach {
                                onvifTypes.putIfAbsent(it.ip, "")
                                add(it.ip, Identify.sadp(it.name, it.mac))
                            }
                        },
                        async {
                            runCatching { Discovery.onvif() }.getOrDefault(emptyList()).filter { it.ip in wanted }.forEach {
                                onvifTypes[it.ip] = it.types
                                add(it.ip, Identify.onvif(it.types, it.scopes, it.name))
                            }
                        },
                        async {
                            if (identify) runCatching { Ssdp.search(wanted) }.getOrDefault(emptyMap()).forEach { add(it.key, it.value) }
                        },
                        async {
                            if (identify) runCatching { Mdns.search(wanted) }.getOrDefault(emptyMap()).forEach { add(it.key, it.value) }
                        },
                    ).awaitAll()
                }
                val known = HashMap<String, String>()
                clues.keys.forEach { known[it] = onvifTypes[it].orEmpty() }
                if (network != null) {
                    if (network.address in wanted) add(network.address, Identify.self(network.address))
                    if (network.gateway in wanted) add(network.gateway, Identify.gateway(network.gateway))
                }

                var latest = emptyList<Host>()
                fun publish(hosts: List<Host>) {
                    latest = hosts
                    val now = System.currentTimeMillis()
                    devices = hosts.map { h ->
                        val local = network?.contains(h.ip) == true
                        Device(
                            h, Identify.identify(h.ports, clues[h.ip] ?: Clues(), h.hostname),
                            firstSeen[h.ip] ?: now, now,
                            if (local) network?.subnet.orEmpty() else "", if (local) network?.gateway.orEmpty() else "",
                        )
                    }
                }

                var discoveryFinished = false
                var last = 0L
                val result = Scanner.scan(
                    addresses, ports, mode == ScanMode.UDP, active, known, { publish(it) },
                ) { d, t ->
                    val now = System.currentTimeMillis()
                    if (d == t || now - last > 200) {
                        last = now
                        done = d
                        total = t
                        discovering = !discoveryFinished
                    }
                    if (d == t) discoveryFinished = true
                }
                publish(result)

                // web pages are read only on ports already found open
                if (identify && !active.cancelled) {
                    identifying = true
                    val limit = Semaphore(8)
                    coroutineScope {
                        for (h in result) {
                            val web = h.ports.filter {
                                it.state == "OPEN" && it.protocol == "tcp" &&
                                    (it.port in WebProbe.PORTS || it.service.startsWith("http"))
                            }.take(3)
                            if (web.isEmpty()) continue
                            launch {
                                limit.withPermit {
                                    for (p in web) if (!active.cancelled) add(h.ip, WebProbe.clues(h.ip, p.port))
                                }
                            }
                        }
                    }
                    publish(latest)
                }
                store.record(networkKey, devices.orEmpty())
                if (!active.cancelled) history.save(addresses.size.toString() + " / " + mode.name, result)
            } catch (e: Exception) {
                scanError = e.message ?: e.javaClass.simpleName
            } finally {
                if (lock.isHeld) lock.release()
                scanning = false
                identifying = false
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

    /** Wi-Fi or Ethernet only; mobile data and VPN addresses are not a local network. */
    private fun localNetwork(context: Context): LocalNetwork? {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        @Suppress("DEPRECATION")
        val networks = listOfNotNull(manager.activeNetwork) + manager.allNetworks
        for (network in networks) {
            val capabilities = manager.getNetworkCapabilities(network) ?: continue
            if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ||
                !(capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
            ) continue
            val link = manager.getLinkProperties(network) ?: continue
            val address = link.linkAddresses.firstOrNull { it.address is Inet4Address } ?: continue
            val gateway = link.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress
            return LocalNetwork(address.address.hostAddress ?: continue, address.prefixLength, gateway.orEmpty())
        }
        return null
    }
}
