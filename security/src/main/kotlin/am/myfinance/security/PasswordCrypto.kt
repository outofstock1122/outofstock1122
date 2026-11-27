package am.myfinance.security

import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Password-based AES-256-GCM used for portable encrypted backups (restorable on a new device).
 * Key derivation: PBKDF2-HMAC-SHA256, 210,000 iterations, 16-byte random salt; 12-byte random IV.
 */
object PasswordCrypto {
    const val ITERATIONS = 210_000
    private val random = SecureRandom()

    data class Sealed(val salt: ByteArray, val iv: ByteArray, val iterations: Int, val ciphertext: ByteArray)

    class WrongPasswordException : Exception("Wrong password or corrupted backup")

    fun deriveKey(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iterations, 256)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(bytes, "AES")
    }

    fun encrypt(plain: ByteArray, password: CharArray, aad: ByteArray? = null): Sealed {
        require(password.size >= 8) { "Password must be at least 8 characters" }
        val salt = ByteArray(16).also(random::nextBytes)
        val iv = ByteArray(12).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(password, salt, ITERATIONS), GCMParameterSpec(128, iv))
        aad?.let(cipher::updateAAD)
        return Sealed(salt, iv, ITERATIONS, cipher.doFinal(plain))
    }

    fun decrypt(s: Sealed, password: CharArray, aad: ByteArray? = null): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, deriveKey(password, s.salt, s.iterations), GCMParameterSpec(128, s.iv))
        aad?.let(cipher::updateAAD)
        return try { cipher.doFinal(s.ciphertext) } catch (e: AEADBadTagException) { throw WrongPasswordException() }
    }
}
