package com.ipcamerarecovery.pro.core

import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.security.SecureRandom
import javax.net.ssl.SSLContext

/** Reads one small web resource without credentials. Used only on ports already found open. */
object WebProbe {
    val PORTS = setOf(80, 81, 88, 443, 5000, 8000, 8008, 8080, 8081, 8443, 8888, 8899)

    fun fetch(ip: String, port: Int, path: String = "/", tls: Boolean = port == 443 || port == 8443, limit: Int = 32768): String = try {
        val plain = Socket()
        plain.connect(InetSocketAddress(ip, port), 1500)
        // certificate checks are off only to read the public login page; nothing secret is ever sent
        val socket = if (!tls) plain else SSLContext.getInstance("TLS")
            .apply { init(null, arrayOf(Scanner.trustAll), SecureRandom()) }.socketFactory.createSocket(plain, ip, port, true)
        socket.use {
            it.soTimeout = 1500
            it.getOutputStream().write("GET $path HTTP/1.0\r\nHost: $ip\r\nConnection: close\r\n\r\n".toByteArray())
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            val end = System.nanoTime() + 3_000_000_000L
            try {
                while (out.size() < limit && System.nanoTime() < end) {
                    val n = it.getInputStream().read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                }
            } catch (e: SocketTimeoutException) {
                // keep what arrived
            }
            out.toString("UTF-8")
        }
    } catch (e: Exception) {
        ""
    }

    private fun header(text: String, name: String) =
        Regex("(?im)^$name:[ \\t]*(.+?)\\r?$").find(text.substringBefore("\r\n\r\n"))?.groupValues?.get(1).orEmpty()

    /** Follows one redirect, and only to the same device. */
    fun clues(ip: String, port: Int): Clues {
        var text = fetch(ip, port)
        if (!text.startsWith("HTTP/")) return Clues()
        val location = header(text, "Location")
        if (location.startsWith("/") && !location.startsWith("//")) {
            val next = fetch(ip, port, location.filter { it.code in 33..126 })
            if (next.startsWith("HTTP/")) text = next
        }
        val title = Regex("(?is)<title[^>]*>(.*?)</title>").find(text)?.groupValues?.get(1)?.trim().orEmpty()
        val realm = Regex("realm=\"([^\"]*)\"").find(header(text, "WWW-Authenticate"))?.groupValues?.get(1).orEmpty()
        return Identify.web(clean(title), clean(header(text, "Server")), clean(realm), port)
    }

    fun clean(s: String) = s.replace(Regex("\\s+"), " ").filter { !it.isISOControl() }.take(100)
}

/** UPnP discovery. A description is fetched only from the address that answered. */
object Ssdp {
    private val TARGET = InetSocketAddress("239.255.255.250", 1900)

    fun search(wanted: Set<String>, timeoutMs: Int = 2500, target: InetSocketAddress = TARGET): Map<String, Clues> {
        val locations = LinkedHashMap<String, MutableSet<String>>()
        val types = HashMap<String, MutableSet<String>>()
        DatagramSocket().use { socket ->
            socket.soTimeout = 300
            val message = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\n" +
                "MX: 1\r\nST: ssdp:all\r\n\r\n").toByteArray()
            repeat(2) { socket.send(DatagramPacket(message, message.size, target)) }
            val end = System.nanoTime() + timeoutMs * 1_000_000L
            var count = 0
            while (System.nanoTime() < end && count < 2000) {
                val packet = DatagramPacket(ByteArray(4096), 4096)
                try {
                    socket.receive(packet)
                } catch (e: SocketTimeoutException) {
                    continue
                }
                count++
                val ip = packet.address.hostAddress ?: continue
                if (ip !in wanted) continue
                val text = String(packet.data, 0, packet.length, Charsets.ISO_8859_1)
                locations.getOrPut(ip) { LinkedHashSet() }
                fun header(name: String) = Regex("(?im)^$name:[ \\t]*(.+?)\\r?$").find(text)?.groupValues?.get(1).orEmpty()
                header("LOCATION").takeIf { it.isNotEmpty() }?.let { locations.getValue(ip).add(it) }
                header("ST").takeIf { ":device:" in it }?.let { types.getOrPut(ip) { HashSet() }.add(it) }
            }
        }
        return locations.entries.associate { (ip, urls) ->
            var clues = Identify.upnp(types[ip].orEmpty().toList(), "", "", "")
            for (url in urls.take(3)) clues = describe(ip, url) + clues
            ip to clues
        }
    }

    fun describe(ip: String, location: String): Clues {
        val uri = try { URI(location) } catch (e: Exception) { return Clues() }
        if (uri.scheme != "http" || uri.host != ip) return Clues() // never follow a device to another host
        val path = uri.rawPath.orEmpty().ifEmpty { "/" } + uri.rawQuery?.let { "?$it" }.orEmpty()
        val reply = WebProbe.fetch(ip, if (uri.port > 0) uri.port else 80, path, tls = false, limit = 131072)
        val body = reply.substringAfter("\r\n\r\n", "")
        return try {
            val root = Xml.parse(body.toByteArray())
            val device = Xml.first(root, "device")
            Identify.upnp(
                Xml.all(root, "deviceType").map { it.textContent.trim() },
                WebProbe.clean(Xml.text(device, "friendlyName")), WebProbe.clean(Xml.text(device, "manufacturer")),
                WebProbe.clean(Xml.text(device, "modelName")),
            )
        } catch (e: Exception) {
            Clues()
        }
    }
}

/** One-shot DNS-SD query. Sent from a normal port, so responders answer us directly (RFC 6762 §6.7). */
object Mdns {
    private val TARGET = InetSocketAddress("224.0.0.251", 5353)
    val SERVICES = listOf(
        "_ipp", "_ipps", "_printer", "_pdl-datastream", "_axis-video", "_googlecast", "_hap", "_airplay",
        "_apple-mobdev2", "_adisk", "_workstation", "_device-info", "_smb", "_http", "_rtsp",
    ).map { "$it._tcp.local" }

    fun query(names: List<String>): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0, 0, 0, 0, (names.size shr 8).toByte(), names.size.toByte(), 0, 0, 0, 0, 0, 0))
        for (name in names) {
            for (label in name.split(".")) {
                val bytes = label.toByteArray()
                out.write(bytes.size)
                out.write(bytes)
            }
            out.write(byteArrayOf(0, 0, 12, 0, 1)) // PTR, IN
        }
        return out.toByteArray()
    }

    data class Answer(val services: Set<String>, val hostname: String, val model: String)

    /** Reads PTR, SRV, A and TXT records. Malformed packets give null. */
    fun parse(data: ByteArray, length: Int = data.size): Answer? = try {
        var at = 12
        fun u8(i: Int): Int {
            require(i < length)
            return data[i].toInt() and 255
        }
        fun u16(i: Int) = u8(i) shl 8 or u8(i + 1)
        fun name(): String {
            val labels = mutableListOf<String>()
            var i = at
            var jumped = false
            var jumps = 0
            while (true) {
                val n = u8(i)
                if (n == 0) {
                    if (!jumped) at = i + 1
                    break
                }
                if (n and 0xC0 == 0xC0) {
                    require(++jumps < 20)
                    if (!jumped) at = i + 2
                    jumped = true
                    i = (n and 0x3F) shl 8 or u8(i + 1)
                    continue
                }
                require(i + 1 + n <= length && labels.size < 40)
                labels.add(String(data, i + 1, n, Charsets.UTF_8))
                i += n + 1
            }
            return labels.joinToString(".")
        }
        val questions = u16(4)
        val records = u16(6) + u16(8) + u16(10)
        repeat(questions) {
            name()
            at += 4
        }
        val services = HashSet<String>()
        var hostname = ""
        var model = ""
        for (r in 0 until minOf(records, 200)) {
            val owner = name()
            val type = u16(at)
            val size = u16(at + 8)
            at += 10
            val next = at + size
            require(next <= length)
            when (type) {
                12 -> if (owner in SERVICES) services.add(owner)
                33 -> {
                    at += 6
                    hostname = name()
                }
                1 -> hostname = hostname.ifEmpty { owner }
                16 -> while (at < next) {
                    val n = u8(at)
                    val entry = String(data, at + 1, minOf(n, next - at - 1), Charsets.UTF_8)
                    if (entry.startsWith("model=")) model = WebProbe.clean(entry.removePrefix("model="))
                    at += n + 1
                }
            }
            at = next
        }
        Answer(services, WebProbe.clean(hostname.removeSuffix(".local")), model)
    } catch (e: Exception) {
        null
    }

    fun search(wanted: Set<String>, timeoutMs: Int = 2500, target: InetSocketAddress = TARGET): Map<String, Clues> {
        val answers = LinkedHashMap<String, Answer>()
        DatagramSocket().use { socket ->
            socket.soTimeout = 300
            repeat(2) {
                for (group in SERVICES.chunked(5)) {
                    val message = query(group)
                    socket.send(DatagramPacket(message, message.size, target))
                }
            }
            val end = System.nanoTime() + timeoutMs * 1_000_000L
            var count = 0
            while (System.nanoTime() < end && count < 2000) {
                val packet = DatagramPacket(ByteArray(9000), 9000)
                try {
                    socket.receive(packet)
                } catch (e: SocketTimeoutException) {
                    continue
                }
                count++
                val ip = packet.address.hostAddress ?: continue
                if (ip !in wanted) continue
                val answer = parse(packet.data, packet.length) ?: continue
                val old = answers[ip]
                answers[ip] = if (old == null) answer else Answer(
                    old.services + answer.services, old.hostname.ifEmpty { answer.hostname }, old.model.ifEmpty { answer.model },
                )
            }
        }
        return answers.mapValues { Identify.mdns(it.value.services, it.value.hostname, it.value.model) }
    }
}
