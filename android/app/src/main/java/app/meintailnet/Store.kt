package app.meintailnet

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
import kotlinx.serialization.encodeToString

/** Lokaler Speicher. Der Zugangsschlüssel ist mit einem Schlüssel aus dem Android-Keystore verschlüsselt. */
class Store(context: Context) {
    private val p = context.getSharedPreferences("store", Context.MODE_PRIVATE)

    var token: String?
        get() = p.getString("token", null)?.let { runCatching { Crypto.decrypt(it) }.getOrNull() }
        set(v) = p.edit { if (v == null) remove("token") else putString("token", Crypto.encrypt(v)) }

    /** Mit Passwort, darum verschlüsselt wie der Zugangsschlüssel. */
    var nas: NasLogin?
        get() = p.getString("nas", null)?.let { runCatching { AppJson.decodeFromString<NasLogin>(Crypto.decrypt(it)) }.getOrNull() }
        set(v) = p.edit { if (v == null) remove("nas") else putString("nas", Crypto.encrypt(AppJson.encodeToString(v))) }

    var nasStatus: NasStatus?
        get() = read("nasStatus", null)
        set(v) = write("nasStatus", v)

    /** Container, die zuletzt liefen. */
    var nasRan: Set<String>
        get() = read("nasRan", emptySet())
        set(v) = write("nasRan", v)

    /** Gemeldete Probleme und wann sie zuletzt bestanden. */
    var nasTold: Map<String, Long>
        get() = read("nasTold", emptyMap())
        set(v) = write("nasTold", v)

    var nasWarn: Boolean
        get() = p.getBoolean("nasWarn", true)
        set(v) = p.edit { putBoolean("nasWarn", v) }

    var nasLive: Boolean
        get() = p.getBoolean("nasLive", true)
        set(v) = p.edit { putBoolean("nasLive", v) }

    var nasLimit: Int
        get() = p.getInt("nasLimit", 90)
        set(v) = p.edit { putInt("nasLimit", v) }

    /** Ablauf in Epoch-Millis, 0 = unbekannt. */
    var tokenExpires: Long
        get() = p.getLong("tokenExpires", 0)
        set(v) = p.edit { putLong("tokenExpires", v) }

    /** Letzte bereits gemeldete Stufe (Tage vor Ablauf), damit nicht mehrfach gemeldet wird. */
    var expiryNotified: Int
        get() = p.getInt("expiryNotified", Int.MAX_VALUE)
        set(v) = p.edit { putInt("expiryNotified", v) }

    var devices: List<Device>
        get() = read("devices", emptyList())
        set(v) = write("devices", v)

    var users: List<User>
        get() = read("users", emptyList())
        set(v) = write("users", v)

    var lastSync: Long
        get() = p.getLong("lastSync", 0)
        set(v) = p.edit { putLong("lastSync", v) }

    var links: Map<String, List<Link>>
        get() = read("links", emptyMap())
        set(v) = write("links", v)

    var watched: Set<String>
        get() = read("watched", emptySet())
        set(v) = write("watched", v)

    var offlineNotified: Set<String>
        get() = read("offlineNotified", emptySet())
        set(v) = write("offlineNotified", v)

    /** Bekannte Geräte und Personen. null = noch nie nachgesehen. */
    var known: Set<String>?
        get() = read("known", null)
        set(v) = write("known", v)

    /** Name des WLANs zuhause. null = Tailscale unterwegs nicht von selbst einschalten. */
    var home: String?
        get() = p.getString("home", null)
        set(v) = p.edit { putString("home", v) }

    var lock: Boolean
        get() = p.getBoolean("lock", false)
        set(v) = p.edit { putBoolean("lock", v) }

    var newWarn: Boolean
        get() = p.getBoolean("newWarn", true)
        set(v) = p.edit { putBoolean("newWarn", v) }

    /** Gemeldete Abmeldungen: Gerät zu Stufe, siehe [signOutStages]. */
    var signOutTold: Map<String, Int>
        get() = read("signOutTold", emptyMap())
        set(v) = write("signOutTold", v)

    var lastExitNode: String?
        get() = p.getString("lastExitNode", null)
        set(v) = p.edit { putString("lastExitNode", v) }

    /** Zuletzt gemeldete neue Version. */
    var updateNotified: String?
        get() = p.getString("updateNotified", null)
        set(v) = p.edit { putString("updateNotified", v) }

    var night: Int
        get() = p.getInt("night", NightMode.DARK)
        set(v) = p.edit { putInt("night", v) }

    var widgets: Map<Int, WidgetConfig>
        get() = read("widgets", emptyMap())
        set(v) = write("widgets", v)

    /** Löscht Schlüssel und Daten, Darstellung und Widget-Designs bleiben. */
    fun clear() {
        val mode = night
        val designs = widgets.mapValues { it.value.copy(device = null, label = "", image = null, tap = null) }
        p.edit { clear(); putInt("night", mode) }
        widgets = designs
    }

    private inline fun <reified T> read(key: String, default: T): T =
        p.getString(key, null)?.let { runCatching { AppJson.decodeFromString<T>(it) }.getOrNull() } ?: default

    private inline fun <reified T> write(key: String, value: T) =
        p.edit { putString(key, AppJson.encodeToString(value)) }
}

private object Crypto {
    private const val ALIAS = "token"
    private const val MODE = "AES/GCM/NoPadding"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build()
            )
            generateKey()
        }
    }

    fun encrypt(text: String): String {
        val c = Cipher.getInstance(MODE).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(c.iv + c.doFinal(text.toByteArray()), Base64.NO_WRAP)
    }

    fun decrypt(data: String): String {
        val raw = Base64.decode(data, Base64.NO_WRAP)
        val c = Cipher.getInstance(MODE)
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, 12))
        return String(c.doFinal(raw, 12, raw.size - 12))
    }
}
