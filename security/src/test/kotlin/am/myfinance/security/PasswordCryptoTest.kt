package am.myfinance.security

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

class PasswordCryptoTest {
    @Test fun `round trip and wrong password`() {
        val data = "financial data ֏ ₽".toByteArray()
        val s = PasswordCrypto.encrypt(data, "correct horse".toCharArray(), "hdr".toByteArray())
        assertThat(PasswordCrypto.decrypt(s, "correct horse".toCharArray(), "hdr".toByteArray())).isEqualTo(data)
        assertThrows(PasswordCrypto.WrongPasswordException::class.java) { PasswordCrypto.decrypt(s, "wrong pass".toCharArray(), "hdr".toByteArray()) }
        assertThrows(PasswordCrypto.WrongPasswordException::class.java) { PasswordCrypto.decrypt(s, "correct horse".toCharArray(), "tampered".toByteArray()) }
    }

    @Test fun `short passwords rejected`() {
        assertThrows(IllegalArgumentException::class.java) { PasswordCrypto.encrypt(byteArrayOf(1), "short".toCharArray()) }
    }
}
