package org.nerogram.client

import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal class TelegramCredentials(val id: Int, val hash: String)

internal fun telegramCredentials(key: String, iv: String, data: String): TelegramCredentials {
    val decoder = Base64.getDecoder()
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(decoder.decode(key), "AES"), GCMParameterSpec(128, decoder.decode(iv)))
    val bytes = cipher.doFinal(decoder.decode(data))
    try {
        val split = bytes.indexOf(':'.code.toByte())
        require(split in 1..10 && bytes.size == split + 33)
        val id = String(bytes, 0, split, Charsets.UTF_8).toIntOrNull()
        require(id != null && id > 0)
        return TelegramCredentials(id, String(bytes, split + 1, 32, Charsets.UTF_8))
    } finally {
        bytes.fill(0)
    }
}
