package com.ipcamerarecovery.pro.core

import java.net.ConnectException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.PortUnreachableException
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

data class PortResult(
    val port: Int, val protocol: String, val state: String, val service: String,
    val banner: String, val responseMs: Long,
)

data class Host(
    val ip: String, val method: String, val responseMs: Long?, val hostname: String,
    val ports: List<PortResult>, val type: String,
)

/** Cancel flag plus a global limit on probes per second. */
class Control(rate: Int = 300) {
    private val interval = 1_000_000_000L / rate.coerceIn(1, 2000)
    private var next = 0L

    @Volatile
    var cancelled = false

    fun gate(): Boolean {
        val wait = synchronized(this) {
            val now = System.nanoTime()
            next = maxOf(now, next + interval)
            next - now
        }
        if (wait > 0) TimeUnit.NANOSECONDS.sleep(wait)
        return !cancelled
    }
}

/** TCP connect and UDP scanning. No SYN scan and no OS fingerprinting. */
object Scanner {
    private val NAMES = mapOf(
        21 to "ftp", 22 to "ssh", 23 to "telnet", 25 to "smtp", 53 to "dns", 80 to "http", 110 to "pop3",
        123 to "ntp", 143 to "imap", 161 to "snmp", 443 to "https", 445 to "smb", 554 to "rtsp", 1883 to "mqtt",
        3306 to "mysql", 3389 to "rdp", 3702 to "ws-discovery", 5060 to "sip", 5432 to "postgresql",
        5900 to "vnc", 6379 to "redis", 8000 to "http-alt", 8080 to "http-alt", 8554 to "rtsp",
        27017 to "mongodb", 37777 to "dahua-private",
    )

    fun tcp(ip: String, port: Int, timeoutMs: Int = 1000): Pair<String, Long> {
        val start = System.nanoTime()
        val state = try {
            Socket().use { it.connect(InetSocketAddress(ip, port), timeoutMs) }
            "OPEN"
        } catch (e: SocketTimeoutException) {
            "FILTERED"
        } catch (e: ConnectException) {
            if (e.message.orEmpty().contains("refused", true)) "CLOSED" else "ERROR"
        } catch (e: Exception) {
            "ERROR"
        }
        return state to (System.nanoTime() - start) / 1_000_000
    }

    fun udp(ip: String, port: Int, timeoutMs: Int = 1500): Pair<String, Long> {
        val start = System.nanoTime()
        val payload = when (port) {
            53 -> byteArrayOf(0x12, 0x34, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 2, 0, 1)
            123 -> ByteArray(48).also { it[0] = 0x1b }
            else -> ByteArray(1)
        }
        val state = try {
            DatagramSocket().use {
                it.soTimeout = timeoutMs
                it.connect(InetSocketAddress(ip, port))
                it.send(DatagramPacket(payload, payload.size))
                it.receive(DatagramPacket(ByteArray(2048), 2048))
                "OPEN"
            }
        } catch (e: SocketTimeoutException) {
            "OPEN|FILTERED"
        } catch (e: PortUnreachableException) {
            "CLOSED"
        } catch (e: Exception) {
            "ERROR"
        }
        return state to (System.nanoTime() - start) / 1_000_000
    }

    internal val trustAll = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {}
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {}
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    // TLS verification is off only for reading a banner; no credentials ever use this socket.
    private fun exchange(ip: String, port: Int, request: String, tls: Boolean): String = try {
        val plain = Socket()
        plain.connect(InetSocketAddress(ip, port), 1500)
        val socket = if (!tls) plain else SSLContext.getInstance("TLS")
            .apply { init(null, arrayOf(trustAll), SecureRandom()) }.socketFactory.createSocket(plain, ip, port, true)
        socket.use {
            it.soTimeout = 1500
            if (request.isNotEmpty()) it.getOutputStream().write(request.toByteArray())
            val buffer = ByteArray(1024)
            val n = it.getInputStream().read(buffer)
            if (n > 0) String(buffer, 0, n, Charsets.ISO_8859_1) else ""
        }
    } catch (e: Exception) {
        ""
    }

    /** Returns service name and banner. Reads a greeting or sends one harmless request. */
    fun detect(ip: String, port: Int): Pair<String, String> {
        var text = if (port in listOf(21, 22, 25, 110, 143, 3306, 5900)) exchange(ip, port, "", false) else ""
        var tls = false
        if (text.isEmpty()) {
            val http = "GET / HTTP/1.0\r\nHost: $ip\r\n\r\n"
            val rtsp = "OPTIONS rtsp://$ip:$port/ RTSP/1.0\r\nCSeq: 1\r\n\r\n"
            if (port == 443 || port == 8443) {
                tls = true
                text = exchange(ip, port, http, true)
            }
            if (text.isEmpty()) {
                tls = false
                for (request in if (port == 554 || port == 8554) listOf(rtsp, http) else listOf(http, rtsp)) {
                    text = exchange(ip, port, request, false)
                    if (text.startsWith("HTTP/") || text.startsWith("RTSP/")) break
                }
            }
        }
        val server = Regex("(?im)^Server:\\s*(.+?)\\r?$").find(text)?.groupValues?.get(1).orEmpty()
        val service = when {
            text.startsWith("RTSP/") -> "rtsp"
            text.startsWith("HTTP/") -> if (tls) "https" else "http"
            text.startsWith("SSH-") -> "ssh"
            text.startsWith("220") && text.contains("ftp", true) -> "ftp"
            text.startsWith("220") && text.contains("smtp", true) -> "smtp"
            text.startsWith("RFB ") -> "vnc"
            else -> (NAMES[port] ?: "unknown") + "?"
        }
        val banner = server.ifEmpty { text.lineSequence().firstOrNull().orEmpty() }
        return service to banner.filter { it.code in 32..126 }.take(100)
    }

    /** Android has no raw ICMP for apps, but the system ping binary works. */
    fun ping(ip: String): Long? = try {
        val binary = if (java.io.File("/system/bin/ping").exists()) "/system/bin/ping" else "ping"
        val process = ProcessBuilder(binary, "-c", "1", "-W", "1", ip).redirectErrorStream(true).start()
        if (!process.waitFor(3, TimeUnit.SECONDS)) {
            process.destroy()
            null
        } else if (process.exitValue() != 0) {
            null
        } else {
            val out = process.inputStream.bufferedReader().readText()
            Regex("time[=<]([\\d.]+)").find(out)?.groupValues?.get(1)?.toDouble()?.toLong()
        }
    } catch (e: Exception) {
        null
    }

    private fun alive(ip: String, control: Control): Pair<String, Long>? {
        if (!control.gate()) return null
        ping(ip)?.let { return "ICMP" to it }
        for (port in listOf(80, 554, 443, 8000, 445, 22)) {
            if (!control.gate()) return null
            val (state, ms) = tcp(ip, port, 700)
            if (state == "OPEN" || state == "CLOSED") return "TCP/$port" to ms
        }
        return null
    }

    fun classify(ports: List<PortResult>, onvifTypes: String): String {
        val open = ports.filter { it.state == "OPEN" && it.protocol == "tcp" }
        return when {
            onvifTypes.contains("NetworkVideoStorage", true) -> "NVR/DVR"
            onvifTypes.contains("NetworkVideoTransmitter", true) -> "IP Camera"
            open.any { it.service.startsWith("rtsp") } -> "Video device (RTSP)"
            open.any { it.port == 37777 } -> "Possible Dahua device"
            open.any { it.port == 9100 || it.port == 631 } -> "Printer"
            open.any { it.port == 3389 } -> "Computer"
            else -> "Unknown"
        }
    }

    /** [known] maps addresses already answered by WS-Discovery or SADP to their advertised types. */
    fun scan(
        targets: List<String>, ports: List<Int>, udp: Boolean, control: Control,
        known: Map<String, String> = emptyMap(), partial: ((List<Host>) -> Unit)? = null,
        progress: (Int, Int) -> Unit,
    ): List<Host> {
        require(ports.size < 65535 || targets.size == 1) { "a full TCP scan is limited to one device" }
        require(targets.size.toLong() * ports.size <= 300_000) { "scan too large; reduce targets or ports" }
        val pool = Executors.newFixedThreadPool(64)
        try {
            val done = AtomicInteger()
            val found = ConcurrentHashMap<String, Pair<String, Long?>>()
            pool.invokeAll(targets.map { ip ->
                java.util.concurrent.Callable {
                    val answer = alive(ip, control)
                    if (answer != null) found[ip] = answer.first to answer.second
                    else if (ip in known) found[ip] = "Discovery reply" to null
                    else if (targets.size == 1 && ports.isNotEmpty()) found[ip] = "unconfirmed" to null
                    progress(done.incrementAndGet(), targets.size)
                }
            })
            val results = ConcurrentHashMap<String, MutableList<PortResult>>()
            val answered = ConcurrentHashMap<String, Boolean>()
            val names = ConcurrentHashMap<String, String>()
            pool.invokeAll(found.keys.map { ip ->
                java.util.concurrent.Callable {
                    names[ip] = try {
                        java.net.InetAddress.getByName(ip).canonicalHostName.takeIf { it != ip }.orEmpty()
                    } catch (e: Exception) {
                        ""
                    }
                }
            })
            // also used for partial results, so devices appear while their ports are still being scanned
            fun snapshot(): List<Host> = found.entries
                .filter { it.value.first != "unconfirmed" || answered[it.key] == true }
                .sortedBy { Scope.toLong(it.key) }
                .map { (ip, how) ->
                    val list = results[ip]?.let { rows -> synchronized(rows) { rows.sortedBy { it.port } } }.orEmpty()
                    val method = if (how.first == "unconfirmed") "TCP scan reply" else how.first
                    Host(ip, method, how.second, names[ip].orEmpty(), list, classify(list, known[ip].orEmpty()))
                }
            partial?.invoke(snapshot())
            val total = found.size * ports.size
            done.set(0)
            val protocol = if (udp) "udp" else "tcp"
            var lastPartial = System.nanoTime()
            for (batch in found.keys.flatMap { ip -> ports.map { ip to it } }.chunked(256)) {
                if (control.cancelled) break
                pool.invokeAll(batch.map { (ip, port) ->
                    java.util.concurrent.Callable {
                        if (control.gate()) {
                            val (state, ms) = if (udp) udp(ip, port) else tcp(ip, port)
                            if (state == "OPEN" || state == "CLOSED") answered[ip] = true
                            // large scans keep only open ports, to bound memory
                            if (state == "OPEN" || ports.size <= 1000) {
                                val (service, banner) = if (state == "OPEN" && !udp) detect(ip, port)
                                else (NAMES[port] ?: "unknown") + "?" to ""
                                results.getOrPut(ip) { java.util.Collections.synchronizedList(mutableListOf()) }
                                    .add(PortResult(port, protocol, state, service, banner, ms))
                            }
                            progress(done.incrementAndGet(), total)
                        }
                    }
                })
                if (partial != null && System.nanoTime() - lastPartial > 1_000_000_000L) {
                    lastPartial = System.nanoTime()
                    partial(snapshot())
                }
            }
            return snapshot()
        } finally {
            pool.shutdownNow()
        }
    }
}
