package dev.yomochi.app

import java.io.File

/**
 * Remembers what a Kobo last said, so the app has something to show right
 * away and while the Kobo sleeps. Lives in the cache: Android may clear it.
 */
object DiskCache {
    private val root by lazy { YomochiApp.app.cacheDir.resolve("Kobos") }

    fun bytes(key: String, koboID: String): ByteArray? = runCatching { file(key, koboID).readBytes() }.getOrNull()

    fun save(data: ByteArray, key: String, koboID: String) {
        runCatching {
            val file = file(key, koboID)
            file.parentFile?.mkdirs()
            val new = File.createTempFile("new", null, file.parentFile)
            new.writeBytes(data)
            if (!new.renameTo(file)) new.delete()
        }
    }

    inline fun <reified T> value(key: String, koboID: String): T? =
        bytes(key, koboID)?.let { runCatching { json.decodeFromString<T>(it.decodeToString()) }.getOrNull() }

    inline fun <reified T> saveValue(value: T, key: String, koboID: String) =
        save(json.encodeToString(value).toByteArray(), key, koboID)

    /** How long ago the entry was saved. */
    fun age(key: String, koboID: String): Long = System.currentTimeMillis() - file(key, koboID).lastModified()

    fun removeAll(koboID: String) {
        folder(koboID).deleteRecursively()
    }

    private fun folder(koboID: String) = root.resolve(name(koboID))
    private fun file(key: String, koboID: String) = folder(koboID).resolve(name(key))

    /** IDs are paths and names with any characters; hash them for the file system. */
    private fun name(text: String) = sha256(text.toByteArray()).copyOf(16).hex()
}
