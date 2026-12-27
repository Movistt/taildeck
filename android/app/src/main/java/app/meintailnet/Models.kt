package app.meintailnet

import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

val AppJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    explicitNulls = false
}

fun parseTime(value: String?): Instant? =
    value?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }

@Serializable
data class Device(
    val id: String = "",
    val nodeId: String = "",
    val name: String = "",
    val hostname: String = "",
    val user: String = "",
    val os: String = "",
    val addresses: List<String> = emptyList(),
    val authorized: Boolean = true,
    val isExternal: Boolean = false,
    val connectedToControl: Boolean? = null,
    val lastSeen: String? = null,
    val clientVersion: String = "",
    val updateAvailable: Boolean = false,
    val tags: List<String> = emptyList(),
    val enabledRoutes: List<String> = emptyList(),
    val expires: String? = null,
    val keyExpiryDisabled: Boolean = false,
) {
    /** Zeitpunkt, an dem Tailscale das Gerät abmeldet. null = nie oder unbekannt. */
    val signOut: Instant? get() = if (keyExpiryDisabled || isExternal) null else parseTime(expires)?.takeIf { it.epochSecond > 1_000_000_000 }

    val key get() = nodeId.ifEmpty { id }
    val shortName get() = name.substringBefore('.').ifEmpty { hostname }
    val ipv4 get() = addresses.firstOrNull { ':' !in it }
    val ipv6 get() = addresses.firstOrNull { ':' in it }
    val isExitNode get() = "0.0.0.0/0" in enabledRoutes

    /** Ältere Antworten kennen connectedToControl nicht, dann zählt der letzte Kontakt. */
    fun isOnline(now: Instant = Instant.now()): Boolean =
        connectedToControl ?: (parseTime(lastSeen)?.let { Duration.between(it, now).toMinutes() < 5 } ?: false)
}

fun daysUntil(t: Instant, now: Instant = Instant.now()): Long = Math.floorDiv(t.epochSecond - now.epochSecond, 86_400L)

/** Hinweis, wenn Tailscale das Gerät in den nächsten 14 Tagen abmeldet. */
fun signOutLabel(d: Device, now: Instant = Instant.now()): String? {
    val days = daysUntil(d.signOut ?: return null, now)
    return when {
        days < 0 -> "Anmeldung abgelaufen"
        days == 0L -> "Wird heute abgemeldet"
        days == 1L -> "Wird morgen abgemeldet"
        days < 14 -> "Wird in $days Tagen abgemeldet"
        else -> null
    }
}

/** Wer bald abgemeldet wird: Gerät zu Stufe 14 oder 2 Tage. Lange nicht benutzte Geräte zählen nicht. */
fun signOutStages(devices: List<Device>, now: Instant = Instant.now()): Map<String, Int> = buildMap {
    for (d in devices) {
        val days = daysUntil(d.signOut ?: continue, now)
        val seen = parseTime(d.lastSeen)
        if (!d.isOnline(now) && (seen == null || daysUntil(now, seen) > 30)) continue
        if (days < 2) put(d.key, 2) else if (days < 14) put(d.key, 14)
    }
}

@Serializable data class DeviceList(val devices: List<Device> = emptyList())

@Serializable
data class User(
    val id: String = "",
    val displayName: String = "",
    val loginName: String = "",
    val type: String = "member",
    val role: String = "member",
    val status: String = "active",
    val currentlyConnected: Boolean = false,
)

@Serializable data class UserList(val users: List<User> = emptyList())

@Serializable
data class Invite(
    val id: String = "",
    val role: String = "member",
    val email: String? = null,
    val inviteUrl: String? = null,
)

@Serializable data class InviteRequest(val role: String)

@Serializable data class KeyInfo(val id: String = "", val expires: String? = null)

@Serializable data class Link(val label: String, val url: String)

/** Online zuerst, danach nach letztem Kontakt. */
fun sortDevices(devices: List<Device>, now: Instant = Instant.now()): List<Device> =
    devices.sortedWith(
        compareByDescending<Device> { it.isOnline(now) }
            .thenByDescending { if (it.isOnline(now)) Instant.EPOCH else parseTime(it.lastSeen) ?: Instant.EPOCH }
            .thenBy { it.shortName.lowercase() }
    )

fun roleLabel(role: String) = when (role) {
    "owner" -> "Inhaber"
    "admin" -> "Admin"
    "member" -> "Benutzer"
    "it-admin" -> "IT-Admin"
    "network-admin" -> "Netzwerk-Admin"
    "billing-admin" -> "Rechnungs-Admin"
    "auditor" -> "Prüfer"
    else -> role
}

fun agoLabel(value: String?, now: Instant = Instant.now()): String {
    val t = parseTime(value) ?: return "offline"
    val d = Duration.between(t, now)
    return when {
        d.toMinutes() < 1 -> "gerade eben"
        d.toMinutes() < 60 -> "vor ${d.toMinutes()} Min."
        d.toHours() < 24 -> "vor ${d.toHours()} Std."
        d.toDays() == 1L -> "vor 1 Tag"
        else -> "vor ${d.toDays()} Tagen"
    }
}

/** tskey-api-<ID>-<Geheimnis> */
fun keyIdOf(token: String): String? =
    token.removePrefix("tskey-api-").takeIf { it != token && '-' in it }?.substringBefore('-')

private const val TOKEN = "tskey-api-"

/**
 * Holt den Schlüssel aus dem Text, auch wenn Leerzeichen, Anführungszeichen oder Sätze dabei sind.
 * Im verdeckten Feld sieht man Reste nicht, darum zählt immer der zuletzt eingefügte Schlüssel.
 */
fun cleanToken(raw: String): String {
    val text = raw.filterNot { it.isWhitespace() && it != ' ' || it in "\u200B\u200C\u200D\u2060\uFEFF" }
    val at = text.lastIndexOf(TOKEN, ignoreCase = true)
    if (at >= 0) return TOKEN + text.substring(at + TOKEN.length).takeWhile { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' }
    return text.trim(' ', '"', '\'', '«', '»', '`')
}

/** Nur grob: Ob der Schlüssel gilt, entscheidet Tailscale. */
fun isToken(value: String) = value.startsWith(TOKEN) && value.length >= TOKEN.length + 8

/** Was an der Eingabe nicht stimmt, oder null, solange sie noch richtig werden kann. */
fun tokenProblem(value: String): String? = when {
    value.isEmpty() || value.startsWith(TOKEN) || TOKEN.startsWith(value) -> null
    value.startsWith("tskey-auth-") -> "Das ist ein «Auth key» zum Anmelden von Geräten. Erstelle weiter unten auf der Seite einen «API access token»."
    value.startsWith("tskey-client-") -> "Das ist ein OAuth-Schlüssel. Nötig ist ein «API access token»."
    value.startsWith("tskey-") -> "Das ist eine andere Schlüsselart. Nötig ist ein «API access token»."
    else -> "Das ist nicht der ganze Schlüssel. Er beginnt mit tskey-api- und wird nur einmal direkt nach dem Erstellen angezeigt."
}
