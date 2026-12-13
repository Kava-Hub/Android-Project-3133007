package com.example.fitness_tracker.data

import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// Use AES-GCM to encrypt each payload and check it when reading it back.
internal class PayloadCipher(private val key: SecretKey) {
    fun encrypt(bytes: ByteArray, label: String): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        // Bind the encrypted bytes to their storage label so moving them to another label fails verification.
        cipher.updateAAD(label.toByteArray(Charsets.UTF_8))
        // Prefix the encrypted payload and authentication tag with the format version and IV needed to read it.
        return byteArrayOf(1) + cipher.iv + cipher.doFinal(bytes)
    }

    fun decrypt(bytes: ByteArray, label: String): ByteArray {
        require(bytes.size >= 29 && bytes[0] == 1.toByte()) { "Invalid encrypted record" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes.copyOfRange(1, 13)))
        cipher.updateAAD(label.toByteArray(Charsets.UTF_8))
        return cipher.doFinal(bytes.copyOfRange(13, bytes.size))
    }
}
