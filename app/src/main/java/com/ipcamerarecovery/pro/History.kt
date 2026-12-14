package com.ipcamerarecovery.pro

import android.content.Context
import com.ipcamerarecovery.pro.core.Host
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class SavedScan(val time: Long, val label: String, val openPorts: Map<String, Set<String>>)

/** Scan results only, in app-private storage. No credentials are ever written. */
class History(context: Context) {
    private val file = File(context.filesDir, "history.json")

    fun load(): List<SavedScan> = try {
        val array = JSONArray(file.readText())
        (0 until array.length()).map { i ->
            val scan = array.getJSONObject(i)
            val devices = scan.getJSONObject("devices")
            SavedScan(scan.getLong("time"), scan.getString("label"), devices.keys().asSequence().associateWith { ip ->
                val ports = devices.getJSONArray(ip)
                (0 until ports.length()).map { ports.getString(it) }.toSet()
            })
        }
    } catch (e: Exception) {
        emptyList()
    }

    fun save(label: String, hosts: List<Host>) {
        val scans = (listOf(SavedScan(System.currentTimeMillis(), label, hosts.associate { h ->
            h.ip to h.ports.filter { it.state == "OPEN" }.map { "${it.protocol}/${it.port}" }.toSet()
        })) + load()).take(50)
        val array = JSONArray()
        for (scan in scans) {
            val devices = JSONObject()
            scan.openPorts.forEach { (ip, ports) -> devices.put(ip, JSONArray(ports)) }
            array.put(JSONObject().put("time", scan.time).put("label", scan.label).put("devices", devices))
        }
        file.writeText(array.toString())
    }
}
