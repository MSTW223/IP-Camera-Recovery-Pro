package com.ipcamerarecovery.pro.core

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** Basic and MD5 Digest for RTSP and HTTP. */
object HttpAuth {
    private fun md5(s: String) = MessageDigest.getInstance("MD5").digest(s.toByteArray())
        .joinToString("") { "%02x".format(it.toInt() and 255) }

    fun header(challenges: List<String>, method: String, uri: String, user: String, password: String): String? {
        for (c in challenges) {
            if (!c.startsWith("Digest", true)) continue
            val p = Regex("(\\w+)=(?:\"([^\"]*)\"|([^,\\s]+))").findAll(c.substring(6))
                .associate { it.groupValues[1].lowercase() to (it.groupValues[2].ifEmpty { it.groupValues[3] }) }
            if (!(p["algorithm"] ?: "MD5").equals("MD5", true)) continue
            val realm = p["realm"].orEmpty()
            val nonce = p["nonce"].orEmpty()
            val ha1 = md5("$user:$realm:$password")
            val ha2 = md5("$method:$uri")
            var extra = ""
            val response = if (p["qop"].orEmpty().split(",").any { it.trim() == "auth" }) {
                val cnonce = md5(SecureRandom().nextLong().toString()).take(16)
                extra = ", qop=auth, nc=00000001, cnonce=\"$cnonce\""
                md5("$ha1:$nonce:00000001:$cnonce:auth:$ha2")
            } else md5("$ha1:$nonce:$ha2")
            val opaque = p["opaque"]?.let { ", opaque=\"$it\"" }.orEmpty()
            return "Digest username=\"$user\", realm=\"$realm\", nonce=\"$nonce\", uri=\"$uri\", " +
                "response=\"$response\"$extra$opaque"
        }
        if (challenges.any { it.startsWith("Basic", true) }) {
            return "Basic " + Base64.getEncoder().encodeToString("$user:$password".toByteArray())
        }
        return null
    }
}
