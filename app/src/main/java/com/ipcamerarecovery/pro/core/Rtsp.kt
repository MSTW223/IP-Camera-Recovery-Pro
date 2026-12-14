package com.ipcamerarecovery.pro.core

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.URLEncoder

/** Each stage is reported on its own; a later stage is never implied by an earlier one. */
data class Validation(
    var connect: String = NOT_TESTED, var options: String = NOT_TESTED, var auth: String = NOT_TESTED,
    var describe: String = NOT_TESTED, var stream: String = NOT_TESTED,
) {
    fun stages() = listOf("connect" to connect, "options" to options, "auth" to auth,
        "describe" to describe, "stream" to stream)

    companion object {
        const val NOT_TESTED = "NOT TESTED"
    }
}

object Rtsp {
    fun stripCredentials(url: String): String = url.replace(Regex("^(rtsp://)[^/]*@"), "$1")

    fun withCredentials(url: String, user: String, password: String): String {
        val clean = stripCredentials(url)
        if (user.isEmpty()) return clean
        fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
        return clean.replaceFirst("rtsp://", "rtsp://${enc(user)}:${enc(password)}@")
    }

    fun masked(url: String, user: String): String =
        if (user.isEmpty()) stripCredentials(url)
        else stripCredentials(url).replaceFirst("rtsp://", "rtsp://$user:****@")

    private class Response(val code: Int, val headers: List<Pair<String, String>>, val body: String) {
        fun header(name: String) = headers.firstOrNull { it.first == name }?.second
    }

    private class Session(val url: String, val user: String, val password: String, timeoutMs: Int) : AutoCloseable {
        private val socket = Socket()
        private var cseq = 0
        private var challenges = emptyList<String>()
        var session: String? = null
        val input: DataInputStream

        init {
            val uri = URI(url)
            socket.connect(InetSocketAddress(uri.host, if (uri.port > 0) uri.port else 554), timeoutMs)
            socket.soTimeout = timeoutMs
            input = DataInputStream(BufferedInputStream(socket.getInputStream()))
        }

        override fun close() = socket.close()

        @Suppress("DEPRECATION")
        private fun read(): Response {
            val status = input.readLine() ?: throw IOException("connection closed")
            if (!status.startsWith("RTSP/")) throw IOException("not an RTSP response")
            val headers = mutableListOf<Pair<String, String>>()
            while (headers.size < 100) {
                val line = input.readLine()?.trim() ?: break
                if (line.isEmpty()) break
                headers.add(line.substringBefore(':').trim().lowercase() to line.substringAfter(':').trim())
            }
            val length = headers.firstOrNull { it.first == "content-length" }?.second?.toIntOrNull() ?: 0
            val body = ByteArray(length.coerceIn(0, 65536))
            input.readFully(body)
            return Response(status.split(" ")[1].toInt(), headers, String(body, Charsets.ISO_8859_1))
        }

        fun request(method: String, uri: String = url, extra: List<String> = emptyList()): Response {
            while (true) {
                cseq++
                val lines = mutableListOf("$method $uri RTSP/1.0", "CSeq: $cseq", "User-Agent: IPCamPro")
                lines.addAll(extra)
                session?.let { lines.add("Session: $it") }
                val auth = if (challenges.isEmpty()) null else HttpAuth.header(challenges, method, uri, user, password)
                auth?.let { lines.add("Authorization: $it") }
                socket.getOutputStream().write((lines.joinToString("\r\n") + "\r\n\r\n").toByteArray())
                val response = read()
                val offered = response.headers.filter { it.first == "www-authenticate" }.map { it.second }
                // retry exactly once with credentials, never loop on a wrong password
                if (response.code != 401 || auth != null || offered.isEmpty() || user.isEmpty()) return response
                challenges = offered
            }
        }

        val usedAuth get() = challenges.isNotEmpty()
    }

    fun validate(url: String, user: String, password: String, timeoutMs: Int = 5000): Validation {
        val result = Validation()
        val session = try {
            Session(stripCredentials(url), user, password, timeoutMs)
        } catch (e: Exception) {
            result.connect = "FAIL (${e.javaClass.simpleName})"
            return result
        }
        result.connect = "PASS"
        session.use { s ->
            try {
                val options = s.request("OPTIONS")
                result.options = if (options.code == 200) "PASS" else "FAIL (${options.code})"
                val describe = s.request("DESCRIBE", extra = listOf("Accept: application/sdp"))
                if (describe.code == 401) {
                    result.auth = "FAIL (401 Unauthorized)"
                    result.describe = "FAIL (401)"
                    return result
                }
                result.describe = if (describe.code == 200) "PASS" else "FAIL (${describe.code})"
                if (describe.code != 200) return result
                result.auth = if (s.usedAuth) "PASS" else "NOT REQUIRED"
                val video = describe.body.indexOf("m=video")
                val control = if (video < 0) null
                else Regex("(?m)^a=control:(\\S+)").find(describe.body.substring(video))?.groupValues?.get(1)
                if (control == null) {
                    result.stream = "FAIL (no video track)"
                    return result
                }
                val base = describe.header("content-base") ?: (s.url.trimEnd('/') + "/")
                val track = if (control.startsWith("rtsp://")) control else base.trimEnd('/') + "/" + control
                val setup = s.request("SETUP", track, listOf("Transport: RTP/AVP/TCP;unicast;interleaved=0-1"))
                if (setup.code != 200) {
                    result.stream = "FAIL (SETUP ${setup.code})"
                    return result
                }
                s.session = setup.header("session")?.substringBefore(';')
                val play = s.request("PLAY", base)
                result.stream = if (play.code == 200 && s.input.read() == '$'.code) "PASS (RTP data received)"
                else "FAIL (no RTP data)"
            } catch (e: Exception) {
                val message = "FAIL (${e.javaClass.simpleName})"
                when (Validation.NOT_TESTED) {
                    result.options -> result.options = message
                    result.describe -> result.describe = message
                    result.stream -> result.stream = message
                }
            }
        }
        return result
    }
}
