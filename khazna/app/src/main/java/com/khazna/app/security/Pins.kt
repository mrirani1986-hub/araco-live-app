package com.khazna.app.security

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** PINs are stored as "iterations:salt:hash" (PBKDF2-HMAC-SHA256, random 16-byte salt). Never in clear. */
object Pins {
    private const val ITER = 120_000

    fun hash(pin: String, salt: ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) }, iter: Int = ITER): String {
        val f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val h = f.generateSecret(PBEKeySpec(pin.toCharArray(), salt, iter, 256)).encoded
        val b = Base64.getEncoder()
        return "$iter:${b.encodeToString(salt)}:${b.encodeToString(h)}"
    }

    fun verify(pin: String, stored: String?): Boolean {
        if (stored.isNullOrBlank()) return false
        val p = stored.split(':')
        if (p.size != 3) return false
        val d = Base64.getDecoder()
        val expected = hash(pin, d.decode(p[1]), p[0].toInt())
        return MessageDigest.isEqual(expected.toByteArray(), stored.toByteArray())
    }

    fun valid(pin: String) = pin.length in 4..8 && pin.all { it.isDigit() }
}
