package app.adamtv.tv.data

import app.adamtv.tv.desktop.AppDirs
import java.io.File
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypts saved logins. On Windows with DPAPI: only this Windows user on this PC can decrypt
 * them (the key is the user's own Windows login). Elsewhere (test builds) a local AES key.
 */
object Crypto {
    private val windows = System.getProperty("os.name").startsWith("Windows")

    fun encrypt(plain: String): String {
        val data = plain.toByteArray()
        val out = if (windows) "d:" + b64(com.sun.jna.platform.win32.Crypt32Util.cryptProtectData(data))
        else {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
            c.init(Cipher.ENCRYPT_MODE, localKey(), GCMParameterSpec(128, iv))
            "a:" + b64(iv + c.doFinal(data))
        }
        return out
    }

    fun decrypt(enc: String): String? = try {
        when {
            enc.startsWith("d:") -> String(com.sun.jna.platform.win32.Crypt32Util.cryptUnprotectData(unb64(enc.substring(2))))
            enc.startsWith("a:") -> {
                val all = unb64(enc.substring(2))
                val c = Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.DECRYPT_MODE, localKey(), GCMParameterSpec(128, all, 0, 12))
                String(c.doFinal(all, 12, all.size - 12))
            }
            else -> null
        }
    } catch (e: Exception) { null }

    private fun b64(b: ByteArray) = Base64.getEncoder().encodeToString(b)
    private fun unb64(s: String) = Base64.getDecoder().decode(s)

    private fun localKey(): SecretKeySpec {
        val f = File(AppDirs.data, ".key")
        if (!f.exists()) {
            f.writeBytes(ByteArray(32).also { SecureRandom().nextBytes(it) })
            f.setReadable(false, false); f.setReadable(true, true)
        }
        return SecretKeySpec(f.readBytes(), "AES")
    }
}
