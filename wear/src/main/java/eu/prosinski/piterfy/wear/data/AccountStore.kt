package eu.prosinski.piterfy.wear.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Szyfr zapisu poświadczeń; w testach podmieniany, na zegarku to klucz AES-GCM w Android Keystore. */
interface SecretBox {
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(data: ByteArray): ByteArray
}

class KeystoreSecretBox(private val alias: String = "piterfy_wear_account") : SecretBox {
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    override fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return cipher.iv + cipher.doFinal(plain)
    }

    override fun decrypt(data: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, 12))
        return cipher.doFinal(data, 12, data.size - 12)
    }
}

interface AccountStore {
    fun load(): Account?
    fun save(account: Account)
    fun clear()
}

/** Konto w SharedPreferences, zaszyfrowane. Uszkodzony zapis albo utracony klucz = brak konta (ponowne logowanie). */
class EncryptedAccountStore(private val prefs: SharedPreferences, private val box: SecretBox) : AccountStore {
    constructor(context: Context) : this(
        context.getSharedPreferences("piterfy_wear_account", Context.MODE_PRIVATE), KeystoreSecretBox(),
    )

    private val json = Json { ignoreUnknownKeys = true }

    override fun load(): Account? {
        val stored = prefs.getString(KEY, null) ?: return null
        return try {
            val plain = box.decrypt(java.util.Base64.getDecoder().decode(stored)).toString(Charsets.UTF_8)
            val o: JsonObject = json.parseToJsonElement(plain).jsonObject
            fun field(name: String) = (o[name] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val account = Account(field("server"), field("user"), field("password"), field("salt"))
            if (account.serverUrl.isEmpty() || account.user.isEmpty() || account.salt.isEmpty()) null else account
        } catch (e: Exception) {
            prefs.edit().remove(KEY).apply()
            null
        }
    }

    override fun save(account: Account) {
        val plain = JsonObject(
            mapOf(
                "server" to JsonPrimitive(account.serverUrl), "user" to JsonPrimitive(account.user),
                "password" to JsonPrimitive(account.password), "salt" to JsonPrimitive(account.salt),
            ),
        ).toString()
        prefs.edit().putString(KEY, java.util.Base64.getEncoder().encodeToString(box.encrypt(plain.toByteArray(Charsets.UTF_8)))).apply()
    }

    override fun clear() { prefs.edit().remove(KEY).apply() }

    private companion object { const val KEY = "account" }
}

object Salt {
    /** Losowa sól Subsonic (hex). */
    fun random(random: SecureRandom = SecureRandom()): String =
        ByteArray(8).also(random::nextBytes).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
}
