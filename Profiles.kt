package io.aimobix.vpn

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.wireguard.config.Config
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class Resolver(
    val title: String,
    val ips: String = "",
) {
    Profile("Profile"),
    Cloudflare("Cloudflare", "1.1.1.1, 1.0.0.1"),
    Google("Google", "8.8.8.8, 8.8.4.4"),
    Quad9("Quad9", "9.9.9.9, 149.112.112.112"),
}

fun parseProfile(
    input: String,
    dns: Resolver = Resolver.Profile,
    active: Boolean = false,
): Config {
    require(input.length in 1..65536)
    var text = Policy.expand(input.trim().removePrefix("\uFEFF"))

    fun parse() = Config.parse(text.byteInputStream())
    val original = parse()
    val peer = original.peers.single()
    val iface = original.getInterface()
    require(iface.addresses.isNotEmpty() && peer.allowedIps.isNotEmpty())
    require(peer.endpoint.orElseThrow { IllegalArgumentException() }.port in 1..65535)
    require(iface.mtu.orElse(1280) in 1280..1500)
    require(iface.dnsServers.size <= 4)
    require(iface.includedApplications.isEmpty() || iface.excludedApplications.isEmpty())
    if (!active) return original
    text = original.toWgQuickString()
    if (dns != Resolver.Profile) {
        text =
            text
                .lineSequence()
                .filterNot { it.startsWith("DNS =", true) }
                .joinToString("\n")
                .replace("[Interface]", "[Interface]\nDNS = ${dns.ips}")
    }
    // Initiate a handshake even if no app has sent traffic yet.
    if (!peer.persistentKeepalive.isPresent) text += "\nPersistentKeepalive = 25\n"
    return parse()
}

class Profiles(
    context: Context,
) {
    private val prefs = context.getSharedPreferences("profiles-v1", Context.MODE_PRIVATE)
    private val alias = "merajx.profiles.v1"

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return store.getKey(alias, null) as? SecretKey ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec
                    .Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            generateKey()
        }
    }

    fun ids() =
        prefs.all.keys
            .filter { it.startsWith("wg-") }
            .sortedBy { prefs.getLong("order-$it", 0) }

    fun favorites(): Set<String> = prefs.getStringSet("favorites", null).orEmpty().toSet()

    fun favorite(
        id: String,
        on: Boolean,
    ) {
        val updated = if (on) favorites() + id else favorites() - id
        prefs.edit().putStringSet("favorites", updated).apply()
    }

    var selected: String
        get() = prefs.getString("current", "").orEmpty()
        set(value) = prefs.edit().putString("current", value).apply()
    var recovery: Boolean
        get() = prefs.getBoolean("recovery", true)
        set(value) = prefs.edit().putBoolean("recovery", value).apply()
    var resolver: Resolver
        get() = Resolver.entries.firstOrNull { it.name == prefs.getString("dns", "") } ?: Resolver.Profile
        set(value) = prefs.edit().putString("dns", value.name).apply()

    fun add(raw: String): String {
        val config = parseProfile(raw)
        val id = "wg-" + UUID.randomUUID().toString()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(id.toByteArray())
        require(cipher.iv.size == 12)
        val data = cipher.iv + cipher.doFinal(config.toWgQuickString().toByteArray())
        check(
            prefs
                .edit()
                .putString(id, Base64.encodeToString(data, Base64.NO_WRAP))
                .putLong("order-$id", System.currentTimeMillis())
                .putString("current", id)
                .commit(),
        )
        return id
    }

    fun read(id: String): String {
        require(id.startsWith("wg-"))
        val data = Base64.decode(requireNotNull(prefs.getString(id, null)), Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data.copyOfRange(0, 12)))
        cipher.updateAAD(id.toByteArray())
        return cipher.doFinal(data, 12, data.size - 12).decodeToString()
    }

    fun delete(id: String) {
        val next = ids().firstOrNull { it != id }.orEmpty()
        check(
            prefs
                .edit()
                .remove(id)
                .putStringSet("favorites", favorites() - id)
                .remove("order-$id")
                .putString("current", next)
                .commit(),
        )
    }
}
