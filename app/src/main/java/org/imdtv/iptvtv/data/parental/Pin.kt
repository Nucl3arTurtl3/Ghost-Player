package org.imdtv.iptvtv.data.parental

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** The PIN and backup word are stored only as salted, repeated SHA-256 hashes. */
object Pin {
    fun hash(secret: String): String {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        return b64.encodeToString(salt) + ":" + b64.encodeToString(derive(norm(secret), salt))
    }
    fun matches(secret: String, stored: String?): Boolean {
        val parts = stored?.split(':')?.takeIf { it.size == 2 } ?: return false
        val salt = runCatching { unb64.decode(parts[0]) }.getOrNull() ?: return false
        return MessageDigest.isEqual(derive(norm(secret), salt), runCatching { unb64.decode(parts[1]) }.getOrNull() ?: return false)
    }
    /** The backup word is typed on a TV keyboard: case and surrounding spaces don't count. */
    private fun norm(s: String) = s.trim().lowercase()
    // Salted SHA-256 repeated, not PBKDF2: the Chromecast's provider threw "Could not generate secret key" (crash on saving the word).
    private fun derive(s: String, salt: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        var h = md.digest(salt + s.toByteArray())
        repeat(20_000) { h = md.digest(h + salt) }
        return h
    }
    private val b64 = Base64.getEncoder()
    private val unb64 = Base64.getDecoder()
}
