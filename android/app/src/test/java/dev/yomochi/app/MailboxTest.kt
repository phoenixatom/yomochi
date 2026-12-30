package dev.yomochi.app

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** The same vectors as the Kobo side, in internal/remote/remote_test.go. */
class MailboxTest {
    @Test fun keys() {
        val link = LinkCode.parse("0123-4567-89ab-cdef-ghjf")!!
        assertEquals("06504da6d8253c12d443e055b449ccc4", link.box)
        assertEquals("dheVv82a3VFEXjHbc5whRj9pzfJF98jXSOnE4QaWJ9s", link.token)
        assertEquals("8869c0615534b6afe7f5fb606471dadbd71d30afdfe3607b15021f0c078e82db", link.key.hex())
        assertEquals("0123-4567-89AB-CDEF-GHJF", link.formatted)
    }

    @Test fun codes() {
        assertEquals("0011110000000000000B", LinkCode.parse("oOiI-lL00-0000-0000-000b")?.value)
        for (bad in listOf("", "0123-4567-89AB-CDEF-GHJ", "0123-4567-89AB-CDEF-GHJK", "1123-4567-89AB-CDEF-GHJF", "0123-4567-89AB-CDEF-GHJU")) {
            assertNull(bad, LinkCode.parse(bad))
        }
        assertEquals("0123-456", LinkCode.format("0123456"))
        assertEquals("", LinkCode.format("—é"))
    }

    /** RFC 5869, test case 3 (no salt), as far as 32 bytes go. */
    @Test fun derivation() {
        assertEquals("8da4e775a563c18f715f802a063c5a31b8a11f5c5ee1879ec3454e5f3c738d2d", hkdf(ByteArray(22) { 0x0b }, ByteArray(0), "").hex())
    }

    /** Sizes around the edges of a chunk, opened the way the Kobo does. */
    @Test fun encrypts() {
        val key = ByteArray(32).also(SecureRandom()::nextBytes)
        val name = "Brontë – “Jane Eyre”.epub"
        val head = """{"name":"Brontë – “Jane Eyre”.epub"}""".toByteArray().size + 2
        val mib = 1 shl 20
        for (size in listOf(0, 10, mib - head - 1, mib - head, mib - head + 1, 2 * mib - head, 2_500_000)) {
            val book = ByteArray(size) { (it * 31).toByte() }
            val sealed = ByteArrayOutputStream().also { Mailbox.encrypt(Trickle(book), name, key, it) }.toByteArray()
            val (openedName, opened) = open(sealed, key)
            assertEquals(name, openedName)
            assertArrayEquals("$size bytes", book, opened)
        }
    }

    @Test fun cutOffDoesNotOpen() {
        val key = ByteArray(32)
        val sealed = ByteArrayOutputStream().also { Mailbox.encrypt(ByteArray(2_500_000).inputStream(), "a.epub", key, it) }.toByteArray()
        assertThrows(AEADBadTagException::class.java) { open(sealed.copyOf(20 + (1 shl 20) + 16), key) }
    }

    private fun open(sealed: ByteArray, key: ByteArray): Pair<String, ByteArray> {
        assertEquals("YOM1", sealed.copyOf(4).decodeToString())
        val fileKey = SecretKeySpec(hkdf(key, sealed.copyOfRange(4, 20), "yomochi/1 file"), "AES")
        val plain = ByteArrayOutputStream()
        var at = 20
        var index = 0
        while (at < sealed.size) {
            val end = minOf(at + (1 shl 20) + 16, sealed.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, fileKey, GCMParameterSpec(128, Mailbox.nonce(index++, end == sealed.size)))
            plain.write(cipher.doFinal(sealed, at, end - at))
            at = end
        }
        val all = plain.toByteArray()
        val length = (all[0].toInt() and 255 shl 8) or (all[1].toInt() and 255)
        val name = json.decodeFromString<Map<String, String>>(all.copyOfRange(2, 2 + length).decodeToString()).getValue("name")
        return name to all.copyOfRange(2 + length, all.size)
    }

    /** Hands out a file in odd pieces, like some apps do. */
    private class Trickle(private val data: ByteArray) : InputStream() {
        private var at = 0
        override fun read() = if (at < data.size) data[at++].toInt() and 255 else -1
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (at == data.size) return -1
            val n = minOf(len, 70_001, data.size - at)
            data.copyInto(b, off, at, at + n)
            at += n
            return n
        }
    }
}
