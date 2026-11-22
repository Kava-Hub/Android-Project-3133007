package com.example.fitness_tracker.data

import javax.crypto.KeyGenerator
import org.junit.Assert.*
import org.junit.Test

class PayloadCipherTest {
    private fun cipher() = PayloadCipher(KeyGenerator.getInstance("AES").apply { init(256) }.generateKey())
    @Test fun roundTripAndFreshNonce() {
        val cipher = cipher()
        val original = "Private activity: 12000 steps".toByteArray()
        val first = cipher.encrypt(original, "activity:0")
        val second = cipher.encrypt(original, "activity:0")
        assertArrayEquals(original, cipher.decrypt(first, "activity:0"))
        assertFalse(first.contentEquals(second))
        assertFalse(first.toString(Charsets.UTF_8).contains("12000 steps"))
    }
    @Test fun modifiedCargoIsRejected() {
        val cipher = cipher(); val encrypted = cipher.encrypt(byteArrayOf(42), "activity:0")
        encrypted[encrypted.lastIndex] = (encrypted.last().toInt() xor 1).toByte()
        assertThrows(Exception::class.java) { cipher.decrypt(encrypted, "activity:0") }
    }
    @Test fun swappedRecordIsRejected() {
        val cipher = cipher(); val encrypted = cipher.encrypt(byteArrayOf(42), "activity:0")
        assertThrows(Exception::class.java) { cipher.decrypt(encrypted, "activity:1") }
    }
    @Test fun wrongKeyIsRejected() {
        val encrypted = cipher().encrypt(byteArrayOf(42), "activity:0")
        assertThrows(Exception::class.java) { cipher().decrypt(encrypted, "activity:0") }
    }
    @Test fun truncatedOrUnknownEnvelopeIsRejected() {
        val cipher = cipher()
        assertThrows(IllegalArgumentException::class.java) { cipher.decrypt(byteArrayOf(1), "activity:0") }
        val encrypted = cipher.encrypt(byteArrayOf(42), "activity:0").also { it[0] = 2 }
        assertThrows(IllegalArgumentException::class.java) { cipher.decrypt(encrypted, "activity:0") }
    }
}
