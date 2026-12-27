package app.meintailnet

import java.time.Instant
import java.net.InetAddress
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ApiTest {
    private val server = MockWebServer().apply { start() }
    private val api = Api("tskey-api-kABC-geheim", server.url("/api/v2").toString())

    @After fun stop() = server.shutdown()

    private fun reply(body: String, code: Int = 200) = server.enqueue(MockResponse().setResponseCode(code).setBody(body))

    @Test fun devices() = runBlocking {
        reply("""{"devices":[{"id":"1","nodeId":"n1","name":"nas.tail1.ts.net","addresses":["100.64.0.1","fd7a::1"],
            "connectedToControl":true,"enabledRoutes":["0.0.0.0/0","::/0"],"neu":{"x":1},"tags":null}]}""")
        val d = api.devices().single()
        assertEquals("nas", d.shortName); assertEquals("100.64.0.1", d.ipv4)
        assertTrue(d.isOnline()); assertTrue(d.isExitNode)
        val r = server.takeRequest()
        assertEquals("/api/v2/tailnet/-/devices?fields=all", r.path)
        assertEquals("Bearer tskey-api-kABC-geheim", r.getHeader("Authorization"))
    }

    @Test fun invite() = runBlocking {
        reply("""[{"id":"9","role":"admin","tailnetId":1,"inviterId":2,"inviteUrl":"https://login.tailscale.com/uinv/abc"}]""")
        assertEquals("https://login.tailscale.com/uinv/abc", api.createInvite("admin").inviteUrl)
        val r = server.takeRequest()
        assertEquals("POST", r.method); assertEquals("/api/v2/tailnet/-/user-invites", r.path)
        assertEquals("""[{"role":"admin"}]""", r.body.readUtf8())
    }

    @Test fun emptyLists() = runBlocking {
        for (body in listOf("null", "null\n", "", "[]")) { reply(body); assertEquals(emptyList<Invite>(), api.invites()) }
        reply("""{"devices":null}"""); assertEquals(emptyList<Device>(), api.devices())
        reply("""{"users":null}"""); assertEquals(emptyList<User>(), api.users())
        reply("""{"devices":[{"id":"1","addresses":null,"enabledRoutes":null,"user":null}]}"""); assertEquals("1", api.devices().single().id)
        reply("""[{"id":"9","role":"member","email":null}]"""); assertEquals("9", api.invites().single().id)
    }

    @Test fun changes() = runBlocking {
        repeat(4) { reply("{}") }
        api.setRole("u1", "member"); api.renameDevice("n1", "nas"); api.deleteDevice("n1"); api.deleteInvite("9")
        server.takeRequest().let { assertEquals("/api/v2/users/u1/role", it.path); assertEquals("""{"role":"member"}""", it.body.readUtf8()) }
        server.takeRequest().let { assertEquals("/api/v2/device/n1/name", it.path); assertEquals("""{"name":"nas"}""", it.body.readUtf8()) }
        server.takeRequest().let { assertEquals("DELETE", it.method); assertEquals("/api/v2/device/n1", it.path) }
        server.takeRequest().let { assertEquals("DELETE", it.method); assertEquals("/api/v2/user-invites/9", it.path) }
    }

    @Test fun errors() = runBlocking {
        reply("""{"message":"nope"}""", 401)
        try { api.users(); fail() } catch (e: ApiException) {
            assertEquals(401, e.code); assertEquals("Zugangsschlüssel ungültig oder abgelaufen: nope", e.message)
        }
    }

    @Test fun tokens() {
        val ok = "tskey-api-kABC123CNTRL-geheim9"
        for (raw in listOf(ok, "  $ok\n", "\"$ok\"", "Dein Schlüssel: $ok bitte aufbewahren", "\u200B$ok", "Tskey-Api-kABC123CNTRL-geheim9", "rest$ok", "tskey-api-kALT-alt$ok", "$ok$ok", "tskey-auth-kA-b$ok")) assertEquals(ok, cleanToken(raw))
        assertTrue(isToken(ok)); assertFalse(isToken("tskey-api-")); assertFalse(isToken("tskey-auth-kA-b"))
        for (part in listOf("", "t", "tskey-", "tskey-api-kA")) assertNull(tokenProblem(part))
        assertTrue("Auth key" in tokenProblem("tskey-auth-kA-b")!!); assertTrue("OAuth" in tokenProblem("tskey-client-kA-b")!!)
        assertTrue("nicht der ganze" in tokenProblem("kABC123CNTRL")!!)
    }

    @Test fun updates() {
        assertTrue(isNewer("v1.10.0", "1.9.3")); assertTrue(isNewer("v1.2.0", "1.1"))
        assertFalse(isNewer("v1.2.0", "1.2.0")); assertFalse(isNewer("v1.1.9", "1.2.0")); assertFalse(isNewer("beta", "1.2.0"))
        fun json(url: String) = """{"tag_name":"v1.3.0","assets":[{"name":"x.exe","browser_download_url":"https://github.com/a/b/x.exe"},{"name":"TailDeck.apk","browser_download_url":"$url"}]}"""
        assertEquals(Update("1.3.0", "https://github.com/a/b/t.apk"), updateFrom(json("https://github.com/a/b/t.apk"), "1.2.0"))
        assertNull(updateFrom(json("https://boese.example/t.apk"), "1.2.0")); assertNull(updateFrom("""{"tag_name":"v2.0.0"}""", "1.2.0"))
    }

    @Test fun helpers() {
        val now = Instant.parse("2026-01-01T12:00:00Z")
        assertEquals("kABC", keyIdOf("tskey-api-kABC-geheim")); assertNull(keyIdOf("tskey-client-x-y"))
        assertEquals("vor 3 Std.", agoLabel("2026-01-01T09:00:00Z", now))
        assertFalse(Device(lastSeen = "2026-01-01T11:00:00Z").isOnline(now))
        assertTrue(Device(lastSeen = "2026-01-01T11:58:00Z").isOnline(now))
        val sorted = sortDevices(
            listOf(
                Device(name = "alt", lastSeen = "2025-01-01T00:00:00Z", connectedToControl = false),
                Device(name = "neu", lastSeen = "2026-01-01T00:00:00Z", connectedToControl = false),
                Device(name = "b", connectedToControl = true), Device(name = "a", connectedToControl = true),
            ), now,
        )
        assertEquals(listOf("a", "b", "neu", "alt"), sorted.map { it.name })
        assertTrue(isTailscaleIp(InetAddress.getByName("100.127.1.1")))
        assertFalse(isTailscaleIp(InetAddress.getByName("100.128.1.1")))
        assertFalse(isTailscaleIp(InetAddress.getByName("192.168.1.1")))
        assertEquals(6L, daysLeft(now.plusSeconds(6 * 86400 + 5).toEpochMilli(), now))
    }
}
