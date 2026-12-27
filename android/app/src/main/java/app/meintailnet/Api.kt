package app.meintailnet

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class ApiException(val code: Int, message: String) : IOException(message)

class Api(private val token: String, private val base: String = "https://api.tailscale.com/api/v2") {

    suspend fun devices(): List<Device> =
        AppJson.decodeFromString<DeviceList>(call("GET", "/tailnet/-/devices?fields=all")).devices

    suspend fun users(): List<User> =
        AppJson.decodeFromString<UserList>(call("GET", "/tailnet/-/users")).users

    /** Ohne offene Einladungen antwortet Tailscale mit null statt mit einer leeren Liste. */
    suspend fun invites(): List<Invite> =
        AppJson.decodeFromString<List<Invite>?>(call("GET", "/tailnet/-/user-invites").ifBlank { "null" }).orEmpty()

    suspend fun createInvite(role: String): Invite =
        AppJson.decodeFromString<List<Invite>>(
            call("POST", "/tailnet/-/user-invites", AppJson.encodeToString(listOf(InviteRequest(role))))
        ).first()

    suspend fun deleteInvite(id: String) { call("DELETE", "/user-invites/${enc(id)}") }

    suspend fun setRole(userId: String, role: String) {
        call("POST", "/users/${enc(userId)}/role", AppJson.encodeToString(mapOf("role" to role)))
    }

    suspend fun approveUser(id: String) { call("POST", "/users/${enc(id)}/approve") }
    suspend fun suspendUser(id: String) { call("POST", "/users/${enc(id)}/suspend") }
    suspend fun restoreUser(id: String) { call("POST", "/users/${enc(id)}/restore") }
    suspend fun deleteUser(id: String) { call("POST", "/users/${enc(id)}/delete") }

    suspend fun renameDevice(id: String, name: String) {
        call("POST", "/device/${enc(id)}/name", AppJson.encodeToString(mapOf("name" to name)))
    }

    suspend fun authorizeDevice(id: String) {
        call("POST", "/device/${enc(id)}/authorized", AppJson.encodeToString(mapOf("authorized" to true)))
    }

    /** Schaltet aus oder ein, dass Tailscale das Gerät nach einer Frist abmeldet. */
    suspend fun setExpiryDisabled(id: String, off: Boolean) {
        call("POST", "/device/${enc(id)}/key", AppJson.encodeToString(mapOf("keyExpiryDisabled" to off)))
    }

    suspend fun deleteDevice(id: String) { call("DELETE", "/device/${enc(id)}") }

    suspend fun key(id: String): KeyInfo =
        AppJson.decodeFromString(call("GET", "/tailnet/-/keys/${enc(id)}"))

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private suspend fun call(method: String, path: String, body: String? = null): String =
        withContext(Dispatchers.IO) {
            val c = URL(base + path).openConnection() as HttpURLConnection
            try {
                c.requestMethod = method
                c.connectTimeout = 15_000
                c.readTimeout = 20_000
                c.instanceFollowRedirects = false
                c.setRequestProperty("Authorization", "Bearer $token")
                c.setRequestProperty("Accept", "application/json")
                if (method == "POST") {
                    c.doOutput = true
                    c.setRequestProperty("Content-Type", "application/json")
                    c.outputStream.use { it.write((body ?: "{}").toByteArray()) }
                }
                val code = c.responseCode
                if (code in 200..299) return@withContext c.inputStream.bufferedReader().use { it.readText() }
                val raw = c.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                val detail = runCatching {
                    AppJson.parseToJsonElement(raw).jsonObject["message"]?.jsonPrimitive?.content
                }.getOrNull()
                throw ApiException(code, describe(code, detail))
            } finally {
                c.disconnect()
            }
        }

    private fun describe(code: Int, detail: String?): String {
        val text = when (code) {
            401 -> "Zugangsschlüssel ungültig oder abgelaufen"
            403 -> "Keine Berechtigung für diese Aktion"
            404 -> "Nicht gefunden"
            429 -> "Zu viele Anfragen, bitte kurz warten"
            else -> "Tailscale meldet Fehler $code"
        }
        return if (detail.isNullOrBlank()) text else "$text: $detail"
    }
}

fun errorText(e: Throwable): String = when (e) {
    is ApiException -> e.message!!
    is IOException -> "Keine Verbindung zu Tailscale"
    else -> "Unerwarteter Fehler: ${e.message ?: e.javaClass.simpleName}"
}
