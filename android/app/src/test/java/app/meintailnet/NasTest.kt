package app.meintailnet

import java.net.Proxy
import java.net.URL
import java.net.URLDecoder
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Nachgestelltes DSM. Antworten im Format echter Geräte, zweistufige Anmeldung mit Code 123456. */
class FakeDsm : Dispatcher() {
    val server = MockWebServer().also { it.dispatcher = this }
    val paths = mutableListOf<String>()
    var expire = false; var stopped = false; var hot = false; var admin = true; var docker = true; var cpu = 9; var redirect: String? = null; var disk = "normal"; var power: String? = null; val names = mutableListOf<String>()
    private var sid = ""
    private var n = 0

    private fun ok(data: String) = MockResponse().setBody("""{"success":true,"data":$data}""")
    private fun bad(code: Int) = MockResponse().setBody("""{"success":false,"error":{"code":$code}}""")

    override fun dispatch(request: RecordedRequest): MockResponse {
        redirect?.let { return MockResponse().setResponseCode(302).setHeader("Location", it) }
        paths += request.path!!
        val q = (request.requestUrl!!.query.orEmpty() + "&" + request.body.readUtf8()).split('&').filter { '=' in it }
            .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        val api = q["api"]
        if (api == "SYNO.API.Info") return ok(
            listOf("SYNO.API.Auth" to 7, "SYNO.Core.System.Utilization" to 1, "SYNO.DSM.Info" to 2, "SYNO.Storage.CGI.Storage" to 1, "SYNO.Docker.Container" to 1, "SYNO.Docker.Container.Resource" to 1, "SYNO.Core.System" to 3)
                .filter { docker || "Docker" !in it.first }.joinToString(",", "{", "}") { """"${it.first}":{"path":"entry.cgi","minVersion":1,"maxVersion":${it.second}}""" }
        )
        if (api == "SYNO.API.Auth") {
            if (q["account"] != "admin" || q["passwd"] != "geh&eim ") return bad(400)
            if (q["device_id"] != "g1" && q["otp_code"] == null) return bad(403)
            if (q["device_id"] != "g1" && q["otp_code"] != "123456") return bad(404)
            sid = "sid${++n}"
            return ok("""{"sid":"$sid","is_portal_port":false${if (q["otp_code"] != null) ",\"device_id\":\"g1\"" else ""}}""")
        }
        if (q["_sid"] != sid || expire) { expire = false; return bad(119) }
        return when (api) {
            "SYNO.Core.System.Utilization" -> if (!admin) bad(105) else ok("""{"cpu":{"user_load":${cpu - 5},"system_load":2,"other_load":3},"memory":{"memory_size":4194304,"real_usage":24},"network":[{"device":"total","rx":2109549,"tx":45097},{"device":"eth0","rx":1,"tx":1}]}""")
            "SYNO.DSM.Info" -> ok("""{"model":"DS918+","temperature":40,"temperature_warn":$hot}""")
            "SYNO.Storage.CGI.Storage" -> ok("""{"volumes":[{"id":"volume_1","vol_path":"/volume1","status":"normal","size":{"total":"38378964738048","used":"26724878606336"}}],"disks":[{"id":"sda","longName":"Laufwerk 1","model":"WD80EFAX-68KNBN0        ","diskType":"SATA","isSsd":false,"temp":36,"status":"normal","overview_status":"normal","smart_status":"normal","remain_life":-1,"exceed_bad_sector_thr":false,"below_remain_life_thr":false},{"id":"nvme0n1","longName":"M.2 1","model":"SNV3400","diskType":"NVMe","isSsd":true,"temp":61,"status":"$disk","overview_status":"$disk","smart_status":"normal","remain_life":93,"exceed_bad_sector_thr":false,"below_remain_life_thr":false}]}""")
            "SYNO.Core.System" -> if (q["version"] != "1") bad(104) else { power = q["method"]; ok("{}") }
            "SYNO.Docker.Container" -> if (q["method"] != "list") { names += q["name"]!!; if (q["name"] != "pihole") bad(114) else { stopped = q["method"] == "stop"; ok("{}") } } else ok("""{"containers":[{"name":"pihole","status":"${if (stopped) "stopped" else "running"}"},{"name":"alt","status":"stopped"}]}""")
            "SYNO.Docker.Container.Resource" -> ok("""{"resources":[{"name":"pihole","cpu":1.25,"memory":21106688}]}""")
            else -> bad(102)
        }
    }
}

class NasTest {
    private val dsm = FakeDsm()
    private val open = { url: URL -> url.openConnection(Proxy.NO_PROXY) }
    private fun client(password: String = "geh&eim ") =
        NasClient(NasLogin("n1", "nas", "http://${dsm.server.hostName}:${dsm.server.port}", "admin", password), open)
    private fun fails(block: suspend () -> Unit): NasException =
        try { runBlocking { block() }; throw AssertionError("kein Fehler") } catch (e: NasException) { e }

    @Before fun start() = dsm.server.start()
    @After fun stop() = dsm.server.shutdown()

    @Test fun readsValues() = runBlocking {
        val c = client()
        assertTrue(fails { c.signIn() }.otp)
        assertTrue(fails { c.signIn("999999") }.otp)
        c.signIn("123456")
        assertEquals("g1", c.login.device)
        val s = c.read()
        assertEquals(NasStatus(s.time, "DS918+", 40, false, 9, 24, 4294967296, 2109549, 45097, listOf(NasSpace("volume1", 70)),
            listOf(NasContainer("pihole", true, 1.25, 21106688), NasContainer("alt", false)),
            listOf(NasDisk("Laufwerk 1", "WD80EFAX-68KNBN0", 36), NasDisk("M.2 1", "SNV3400", 61, life = 93))), s)
        assertEquals(61, s.degrees); assertFalse(s.tooHot)
        assertFalse("Passwort steht in der Adresse", dsm.paths.any { "passwd" in it || "otp_code" in it })
        // Abgelaufene Sitzung: neue Anmeldung ohne Code, weil das Gerät bekannt ist
        dsm.expire = true
        assertEquals(9, c.read().cpu)
    }

    @Test fun explainsProblems() = runBlocking {
        fails { client("falsch").signIn() }.let { assertTrue(it.auth); assertFalse(it.otp); assertEquals("Benutzer oder Passwort stimmt nicht", it.message) }
        val c = client(); c.signIn("123456"); dsm.admin = false
        assertTrue(fails { c.read() }.auth)
        dsm.server.shutdown()
        assertFalse(fails { client().signIn() }.auth)
    }

    @Test fun withoutContainerManager() = runBlocking {
        dsm.docker = false
        val c = client(); c.signIn("123456")
        assertNull(c.read().containers)
    }

    @Test fun findsPort() = runBlocking {
        val host = dsm.server.hostName; val port = dsm.server.port
        assertEquals("http://$host:$port", NasClient.probe(host, port, open))
        // DSM leitet HTTP oft auf einen anderen Anschluss mit HTTPS um
        val tls = FakeDsm()
        val cert = okhttp3.tls.HeldCertificate.Builder().addSubjectAlternativeName("falscher.name").build()
        tls.server.useHttps(okhttp3.tls.HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory(), false)
        tls.server.start()
        dsm.redirect = "https://nas.example:${tls.server.port}/"
        assertEquals("https://$host:${tls.server.port}", NasClient.probe(host, port, open))
        tls.server.shutdown()
        dsm.redirect = null; dsm.server.shutdown()
        assertTrue("DSM" in fails { NasClient.probe(host, port, open) }.message!!)
    }

    @Test fun commands() = runBlocking {
        val c = client(); c.signIn("123456")
        c.container("pihole", ContainerCommand.STOP); assertTrue(dsm.stopped)
        // Auch mit abgelaufener Sitzung
        dsm.expire = true
        c.container("pihole", ContainerCommand.START); assertFalse(dsm.stopped)
        assertFalse(fails { c.container("123", ContainerCommand.STOP) }.auth); assertEquals("\"123\"", dsm.names.last())
        c.power(restart = true); assertEquals("reboot", dsm.power)
    }

    @Test fun sickDisk() = runBlocking {
        dsm.disk = "crashed"
        val c = client(); c.signIn("123456")
        assertEquals("Problem mit M.2 1: DSM meldet «crashed»", nasProblems(c.read(), 90, emptySet())["disk:M.2 1"])
        assertEquals(setOf("heat:a"), nasProblems(NasStatus(disks = listOf(NasDisk("a", temp = 62, hot = true), NasDisk("b", temp = 40))), 90, emptySet()).keys)
    }

    @Test fun signOut() {
        val now = java.time.Instant.parse("2026-12-27T12:00:00Z")
        fun d(key: String, expires: String?, off: Boolean = false, seen: String = "2026-12-27T11:59:00Z") = Device(nodeId = key, expires = expires, keyExpiryDisabled = off, lastSeen = seen)
        val list = listOf(d("a", "2027-01-05T13:00:00Z"), d("b", "2026-12-28T13:00:00Z"), d("c", "2026-12-28T13:00:00Z", true), d("d", "0001-01-01T00:00:00Z"), d("e", "2027-03-01T00:00:00Z"), d("f", "2026-12-20T00:00:00Z", seen = "2026-10-01T00:00:00Z"), d("g", "2026-12-27T11:00:00Z"))
        assertEquals(mapOf("a" to 14, "b" to 2, "g" to 2), signOutStages(list, now))
        assertEquals(listOf("Wird in 9 Tagen abgemeldet", "Wird morgen abgemeldet", null, null, null, "Anmeldung abgelaufen", "Anmeldung abgelaufen"), list.map { signOutLabel(it, now) })
    }

    @Test fun problems() {
        val s = NasStatus(cpu = 95, ram = 20, hot = true, temperature = 66, space = listOf(NasSpace("volume1", 91), NasSpace("volume2", 10)),
            containers = listOf(NasContainer("pihole", false), NasContainer("alt", false)))
        assertEquals(setOf("cpu", "space:volume1", "hot", "c:pihole"), nasProblems(s, 90, setOf("pihole")).keys)
        assertTrue(nasProblems(s.copy(cpu = 5, hot = false), 95, emptySet()).isEmpty())
        assertEquals(listOf("0 B/s", "999 B/s", "2.1 MB/s", "45 KB/s"), listOf(0L, 999L, 2109549L, 45097L).map(::rateText))
    }
}
