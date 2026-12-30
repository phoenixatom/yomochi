package dev.yomochi.app

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Request

/**
 * A Kobo's link code: what's needed to send it books from anywhere.
 * The protocol is in docs/remote.md.
 *
 * [value] is normalized, as used for keys.
 */
@JvmInline
value class LinkCode private constructor(val value: String) {
    /** Groups of four: "ABCD-EFGH-…". */
    val formatted get() = format(value)

    private fun derive(info: String) = hkdf(value.toByteArray(), ByteArray(0), info)

    val token: String get() = Base64.getUrlEncoder().withoutPadding().encodeToString(derive("yomochi/1 token"))
    val box: String get() = sha256(derive("yomochi/1 token")).copyOf(16).hex()
    val key: ByteArray get() = derive("yomochi/1 key")

    companion object {
        private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
        const val LENGTH = 20

        /** Null if it isn't a link code, or has a typo. */
        fun parse(text: String): LinkCode? {
            val code = characters(text)
            if (code.length != LENGTH || code.any { it !in ALPHABET }) return null
            val check = ALPHABET[sha256(code.dropLast(1).toByteArray())[0].toInt() and 31]
            return if (code.last() == check) LinkCode(code) else null
        }

        /** Letters and digits, with lookalikes replaced. */
        fun characters(text: String): String = buildString {
            for (c in text) when (val upper = if (c in 'a'..'z') c - 32 else c) {
                'O' -> append('0')
                'I', 'L' -> append('1')
                in 'A'..'Z', in '0'..'9' -> append(upper)
                else -> {}
            }
        }

        fun format(text: String) = characters(text).take(LENGTH).chunked(4).joinToString("-")
    }
}

/** Encrypts books and leaves them for a Kobo to collect. */
class Mailbox(val code: LinkCode, private val server: String = "https://yomochi-relay.seastack.mv") {
    @Serializable data class Item(val id: String)
    @Serializable private data class ItemsAnswer(val items: List<Item>)

    /** Books the Kobo hasn't collected yet. */
    suspend fun waiting(): List<Item> =
        json.decodeFromString<ItemsAnswer>(Http.text(request().build(), Http.server)).items

    /** Encrypts and uploads a book. Returns its ID in the mailbox. */
    suspend fun send(file: Outgoing, progress: (Double) -> Unit): String {
        if (file.size > LARGEST_BOOK) {
            throw KoboError("Books sent from anywhere can be up to 95 MB. Send this one at home, over Wi‑Fi.")
        }
        val encrypted = file.temporary()
        try {
            withContext(Dispatchers.IO) {
                val context = coroutineContext
                file.open().use { input ->
                    encrypted.outputStream().buffered().use { encrypt(input, file.name, code.key, it) { context.ensureActive() } }
                }
            }
            val id = ByteArray(16).also(random::nextBytes).hex()
            Http.text(request(id).put(FileBody(encrypted.length(), encrypted::inputStream, progress)).build(), Http.server)
            return id
        } finally {
            encrypted.delete()
        }
    }

    private fun request(item: String? = null) = Request.Builder()
        .url(listOfNotNull(server, "v1/box", code.box, item).joinToString("/"))
        .header("Authorization", "Bearer ${code.token}")

    companion object {
        const val LARGEST_BOOK = 95_000_000L
        private const val CHUNK = 1 shl 20
        private val random = SecureRandom()

        fun encrypt(input: InputStream, name: String, key: ByteArray, output: OutputStream, check: () -> Unit = {}) {
            val salt = ByteArray(16).also(random::nextBytes)
            output.write("YOM1".toByteArray())
            output.write(salt)
            val fileKey = SecretKeySpec(hkdf(key, salt, "yomochi/1 file"), "AES")

            val head = buildJsonObject { put("name", name) }.toString().toByteArray()
            // One byte more than a chunk tells whether this is the last.
            val pending = ByteArray(CHUNK + 1)
            pending[0] = (head.size shr 8).toByte()
            pending[1] = head.size.toByte()
            head.copyInto(pending, 2)
            var filled = head.size + 2
            var index = 0
            while (true) {
                check()
                while (filled <= CHUNK) {
                    val n = input.read(pending, filled, CHUNK + 1 - filled)
                    if (n < 0) break
                    filled += n
                }
                val last = filled <= CHUNK
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, fileKey, GCMParameterSpec(128, nonce(index, last)))
                output.write(cipher.doFinal(pending, 0, minOf(filled, CHUNK)))
                if (last) return
                pending[0] = pending[CHUNK]
                filled = 1
                index++
            }
        }

        fun nonce(index: Int, last: Boolean): ByteArray =
            ByteBuffer.allocate(12).put(ByteArray(7)).putInt(index).put(if (last) 1 else 0).array()
    }
}

/** HKDF-SHA256 for 32 bytes of output, which is one round. */
fun hkdf(secret: ByteArray, salt: ByteArray, info: String): ByteArray {
    fun hmac(key: ByteArray, data: ByteArray) =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)
    val extracted = hmac(if (salt.isEmpty()) ByteArray(32) else salt, secret)
    return hmac(extracted, info.toByteArray() + 1)
}

fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)
fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
