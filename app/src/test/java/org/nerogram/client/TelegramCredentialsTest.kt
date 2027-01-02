package org.nerogram.client

import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import org.junit.Assert.*
import org.junit.Test

class TelegramCredentialsTest {
    @Test fun decryptsBothParametersAndRejectsModifiedData() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
        val hash = "ab".repeat(16)
        val data = cipher.doFinal("123:$hash".toByteArray())
        fun encode(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)
        fun read() = telegramCredentials(encode(key.encoded), encode(cipher.iv), encode(data))
        val credentials = read()
        assertEquals(123, credentials.id)
        assertEquals(hash, credentials.hash)
        data[0] = data[0].inc()
        assertThrows(AEADBadTagException::class.java) { read() }
    }

    @Test fun packagedParametersAreReadableWhenConfigured() {
        if (BuildConfig.APP_DATA.isEmpty()) return
        val credentials = telegramCredentials(BuildConfig.APP_KEY, BuildConfig.APP_IV, BuildConfig.APP_DATA)
        assertTrue(credentials.id > 0 && credentials.hash.matches(Regex("[0-9a-fA-F]{32}")))
    }
}
