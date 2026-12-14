package com.ipcamerarecovery.pro.core

import java.net.Inet4Address
import java.net.InetAddress

/** Scan-scope validation: only private, loopback and link-local IPv4 targets. */
object Scope {
    const val MAX_HOSTS = 1024

    fun toLong(ip: String): Long {
        val p = ip.trim().split(".")
        require(p.size == 4) { "invalid IP address: $ip" }
        return p.fold(0L) { acc, s ->
            val n = s.toIntOrNull()
            require(n != null && n in 0..255 && s.length <= 3) { "invalid IP address: $ip" }
            acc * 256 + n
        }
    }

    private fun text(v: Long) = "${v shr 24 and 255}.${v shr 16 and 255}.${v shr 8 and 255}.${v and 255}"

    private fun allowed(v: Long): Boolean {
        fun inside(net: String, bits: Int) = v shr (32 - bits) == toLong(net) shr (32 - bits)
        return inside("10.0.0.0", 8) || inside("172.16.0.0", 12) || inside("192.168.0.0", 16) ||
            inside("127.0.0.0", 8) || inside("169.254.0.0", 16)
    }

    fun checkIp(ip: String): String {
        val v = toLong(ip)
        require(allowed(v)) { "$ip is outside the permitted private IPv4 ranges" }
        return text(v)
    }

    /** Resolve once and return the checked address so a later lookup cannot change it. */
    fun resolve(host: String): String {
        val address = InetAddress.getAllByName(host.trim()).firstOrNull { it is Inet4Address }
        return checkIp(requireNotNull(address?.hostAddress) { "cannot resolve $host" })
    }

    /** "192.168.1.5", "192.168.1.0/24", "192.168.1.10-30", comma separated. */
    fun parseTargets(input: String): List<String> {
        val out = LinkedHashSet<String>()
        for (part in input.split(",").map { it.trim() }.filter { it.isNotEmpty() }) {
            val range: LongRange = when {
                '/' in part -> {
                    val bits = requireNotNull(part.substringAfter('/').toIntOrNull()) { "invalid CIDR: $part" }
                    require(bits in 22..32) { "range must be /22 or smaller" }
                    val size = 1L shl (32 - bits)
                    val base = toLong(part.substringBefore('/')) / size * size
                    if (bits >= 31) base until base + size else base + 1 until base + size - 1
                }
                '-' in part -> {
                    val first = part.substringBefore('-').trim()
                    var last = part.substringAfter('-').trim()
                    if ('.' !in last) last = first.substringBeforeLast('.') + "." + last
                    toLong(first)..toLong(last)
                }
                else -> toLong(part)..toLong(part)
            }
            require(!range.isEmpty() && range.last - range.first < MAX_HOSTS) { "invalid or oversized range: $part" }
            for (v in range) out.add(checkIp(text(v)))
            require(out.size <= MAX_HOSTS) { "more than $MAX_HOSTS targets" }
        }
        require(out.isNotEmpty()) { "no targets given" }
        return out.toList()
    }
}
