package dev.yomochi.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Remembers each Kobo's PIN and link code, encrypted with a key that stays in
 * the phone's Keystore.
 */
object Secrets {
    fun pin(koboID: String): String? = value("pin:$koboID")
    fun savePIN(pin: String?, koboID: String) = save("pin:$koboID", pin)

    fun link(koboID: String): LinkCode? = value("link:$koboID")?.let(LinkCode::parse)
    fun saveLink(link: LinkCode?, koboID: String) = save("link:$koboID", link?.value)

    private const val KEY = "yomochi-secrets"
    private val prefs by lazy { YomochiApp.app.getSharedPreferences("secrets", Context.MODE_PRIVATE) }
    /** Decrypted already; the Keystore is slow to ask for every frame. */
    private val known = HashMap<String, String?>()

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
            generateKey()
        }
    }

    @Synchronized private fun value(name: String): String? = known.getOrPut(name) {
        val saved = prefs.getString(name, null) ?: return null
        runCatching {
            val (nonce, sealed) = saved.split(' ').map { Base64.decode(it, Base64.NO_WRAP) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, nonce))
            cipher.updateAAD(name.toByteArray())
            cipher.doFinal(sealed).decodeToString()
        }.getOrNull()
    }

    @Synchronized private fun save(name: String, value: String?) {
        if (value == null) {
            known.remove(name)
            prefs.edit { remove(name) }
            return
        }
        known[name] = value
        runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            cipher.updateAAD(name.toByteArray())
            val sealed = cipher.doFinal(value.toByteArray())
            val text = listOf(cipher.iv, sealed).joinToString(" ") { Base64.encodeToString(it, Base64.NO_WRAP) }
            prefs.edit { putString(name, text) }
        }
    }
}
