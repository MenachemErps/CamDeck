package app.camdeck.rip

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import app.camdeck.data.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Where ripped music is saved. This is a separate share from the music-library shares in Settings \u2192 Music, which CamDeck only
 * ever reads: this one has its own login that is allowed to write, so the library shares can stay read-only.
 */
data class RipDest(
    val host: String = "",
    val share: String = "",
    /** Folder inside the share that receives Artist/Album folders. Blank = the top of the share. */
    val folder: String = "",
    val user: String = "",
    val domain: String = "",
    /** Only SMB 3 with encryption. Off: SMB 2.0.2 to 3.1.1, still signed. */
    val encrypt: Boolean = true,
) {
    val ready: Boolean get() = host.isNotBlank() && share.isNotBlank() && user.isNotBlank()
    val display: String get() = "\\\\$host\\$share" + if (folder.isNotBlank()) "\\" + folder.replace('/', '\\') else ""

    fun toJson(): JSONObject = JSONObject().put("host", host).put("share", share).put("folder", folder)
        .put("user", user).put("domain", domain).put("encrypt", encrypt)

    companion object {
        fun fromJson(o: JSONObject) = RipDest(
            host = o.optString("host"), share = o.optString("share"), folder = o.optString("folder"),
            user = o.optString("user"), domain = o.optString("domain"), encrypt = o.optBoolean("encrypt", true),
        )

        /** Accepts "nas", "192.168.1.5", "\\\\nas" and drops anything after the host. */
        fun cleanHost(s: String): String = s.trim().trim('\\', '/').substringBefore('\\').substringBefore('/')

        fun cleanPath(s: String): String = s.trim().replace('/', '\\').trim('\\')
    }
}

/** Rip settings. The defaults suit most drives; a slower speed and C2 checking are for stubborn discs. */
data class RipConfig(
    /** 0 = as fast as the drive goes. 1x is 176 kB/s. */
    val speedX: Int = 10,
    val useC2: Boolean = false,
    /** Use the photo of the case as the cover when no official cover is found. */
    val photoAsCover: Boolean = true,
    /** 0..8; higher = smaller files, more work for the tablet. */
    val flacLevel: Int = 3,
    /** Open the tray when the disc has been read, so the next one can go in. */
    val ejectWhenDone: Boolean = true,
) {
    fun toJson(): JSONObject = JSONObject().put("speedX", speedX).put("useC2", useC2).put("photoAsCover", photoAsCover)
        .put("flacLevel", flacLevel).put("eject", ejectWhenDone)

    companion object {
        fun fromJson(o: JSONObject): RipConfig {
            val d = RipConfig()
            return RipConfig(
                speedX = o.optInt("speedX", d.speedX).coerceIn(0, 52), useC2 = o.optBoolean("useC2", d.useC2),
                photoAsCover = o.optBoolean("photoAsCover", d.photoAsCover), flacLevel = o.optInt("flacLevel", d.flacLevel).coerceIn(0, 8),
                ejectWhenDone = o.optBoolean("eject", d.ejectWhenDone),
            )
        }
    }
}

/**
 * Saved in the same private cache file as the music-share list. The password is encrypted with a key kept in the Android
 * Keystore, is never logged, and is never in a backup or an export.
 */
object RipPrefs {
    private const val KEY_ALIAS = "camdeck_rip"
    private const val DEST = "rip_dest"
    private const val PW = "rip_pw"
    private const val CFG = "rip_cfg"

    private val _dest = MutableStateFlow(RipDest())
    val dest: StateFlow<RipDest> = _dest
    private val _config = MutableStateFlow(RipConfig())
    val config: StateFlow<RipConfig> = _config
    @Volatile private var loaded = false

    fun load() {
        if (loaded || !Prefs.ready) return
        synchronized(this) {
            if (loaded) return
            loaded = true
            _dest.value = try { Prefs.getCache(DEST)?.let { RipDest.fromJson(JSONObject(it)) } ?: RipDest() } catch (_: Exception) { RipDest() }
            _config.value = try { Prefs.getCache(CFG)?.let { RipConfig.fromJson(JSONObject(it)) } ?: RipConfig() } catch (_: Exception) { RipConfig() }
        }
    }

    fun current(): RipDest { load(); return _dest.value }
    fun currentConfig(): RipConfig { load(); return _config.value }

    /** [password] null or empty keeps the saved one. */
    fun save(d: RipDest, password: CharArray?) {
        load()
        val clean = d.copy(host = RipDest.cleanHost(d.host), share = RipDest.cleanPath(d.share), folder = RipDest.cleanPath(d.folder), user = d.user.trim(), domain = d.domain.trim())
        synchronized(this) {
            if (password != null && password.isNotEmpty()) {
                Prefs.putCache(PW, encrypt(password))
                password.fill('\u0000')
            }
            Prefs.putCache(DEST, clean.toJson().toString())
            _dest.value = clean
        }
    }

    fun saveConfig(c: RipConfig) {
        load()
        Prefs.putCache(CFG, c.toJson().toString())
        _config.value = c
    }

    fun hasPassword(): Boolean = Prefs.getCache(PW) != null

    /** The saved password, or null when there is none or it can't be decrypted (then it must be typed again). */
    fun password(): CharArray? {
        val s = Prefs.getCache(PW) ?: return null
        return try {
            val parts = s.split(":", limit = 2)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)))
            val bytes = c.doFinal(Base64.decode(parts[1], Base64.NO_WRAP))
            val chars = String(bytes, Charsets.UTF_8).toCharArray()
            bytes.fill(0)
            chars
        } catch (_: Exception) {
            null
        }
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return g.generateKey()
    }

    private fun encrypt(pw: CharArray): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val bytes = String(pw).toByteArray(Charsets.UTF_8)
        val ct = c.doFinal(bytes)
        bytes.fill(0)
        return Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP)
    }
}
