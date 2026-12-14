package com.ipcamerarecovery.pro.core

/** The phone's own IPv4 network as Android reports it. */
data class LocalNetwork(val address: String, val prefix: Int, val gateway: String) {
    private fun base(bits: Int): Long {
        val size = 1L shl (32 - bits)
        return Scope.toLong(address) / size * size
    }

    val subnet: String get() = "${dotted(base(prefix))}/$prefix"

    fun contains(ip: String): Boolean = try {
        val size = 1L shl (32 - prefix)
        Scope.toLong(ip) - base(prefix) in 0 until size
    } catch (e: IllegalArgumentException) {
        false
    }

    /** The real subnet, limited to the /24 around the phone when it is larger than a scan allows. */
    fun defaultTargets(): String {
        val bits = if (prefix in 22..30) prefix else 24
        return "${dotted(base(bits))}/$bits"
    }

    private fun dotted(v: Long) = "${v shr 24 and 255}.${v shr 16 and 255}.${v shr 8 and 255}.${v and 255}"
}

data class Device(
    val host: Host, val identification: Identification, val firstSeen: Long, val lastSeen: Long,
    val subnet: String = "", val gateway: String = "",
) {
    val ip get() = host.ip
    val openPorts get() = host.ports.filter { it.state == "OPEN" }
    val name get() = identification.clues.name.ifEmpty { host.hostname }
}

enum class DeviceSort { IP, OPEN_PORTS, TYPE }

fun List<Device>.view(query: String, type: DeviceType?, knownOnly: Boolean, sort: DeviceSort): List<Device> {
    val q = query.trim().lowercase()
    val selected = filter { d ->
        (type == null || d.identification.type == type) &&
            (!knownOnly || d.identification.type != DeviceType.UNKNOWN) &&
            (q.isEmpty() || listOf(d.ip, d.host.hostname, d.name, d.identification.clues.manufacturer)
                .any { q in it.lowercase() })
    }
    val byIp = compareBy<Device> { Scope.toLong(it.ip) }
    return selected.sortedWith(
        when (sort) {
            DeviceSort.IP -> byIp
            DeviceSort.OPEN_PORTS -> compareByDescending<Device> { it.openPorts.size }.then(byIp)
            DeviceSort.TYPE -> compareBy<Device> { it.identification.type.ordinal }.then(byIp)
        },
    )
}
