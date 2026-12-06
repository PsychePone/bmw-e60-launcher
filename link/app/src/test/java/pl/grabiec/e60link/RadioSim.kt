package pl.grabiec.e60link

import org.junit.Assume.assumeTrue
import org.junit.Test
import pl.grabiec.e60link.proto.LineIO
import pl.grabiec.e60link.proto.LinkProto
import pl.grabiec.e60link.proto.Pairing
import pl.grabiec.e60link.proto.SecureChannel
import pl.grabiec.e60link.proto.SessionAuth
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Symulator radia do testu z prawdziwym telefonem bez auta (komputer w tej samej sieci co telefon).
 * Uruchomienie: gradlew testDebugUnitTest --tests '*RadioSim*' -Dsim=<IP telefonu> -Dsimlog=<plik>
 * Paruje się (zgadza się na kod sam – kod do porównania w logu), potem loguje trasy i muzykę z telefonu.
 * Bez -Dsim test jest pomijany.
 */
class RadioSim {
    @Test fun sim() {
        val host = System.getProperty("sim").orEmpty()
        assumeTrue(host.isNotBlank())
        val log = File(System.getProperty("simlog") ?: "radiosim.log")
        val keyFile = File(log.parentFile, "radiosim.key")
        fun out(s: String) { log.appendText("${java.time.LocalTime.now().withNano(0)} $s\n") }
        val radioId = "sim-radio"
        val until = System.currentTimeMillis() + 20 * 60_000
        out("start, telefon $host:${LinkProto.PORT}")
        while (System.currentTimeMillis() < until) {
            try {
                Socket().use { s ->
                    s.connect(InetSocketAddress(host, LinkProto.PORT), 3000)
                    s.soTimeout = 120_000
                    val l = LineIO(s.getInputStream(), s.getOutputStream())
                    if (!keyFile.exists()) {
                        val p = Pairing(true, radioId)
                        l.write(LinkProto.obj("t" to "pair1", "id" to radioId, "name" to "BMW E60 (symulator)", "commit" to LinkProto.b64(p.commit())))
                        val m2 = l.read()!!
                        if (m2.optString("t") != "pair2") { out("telefon: ${m2}"); Thread.sleep(5000); return@use }
                        p.onPhoneKey(m2.getString("id"), m2.getString("name"), LinkProto.unb64(m2.getString("pub")), LinkProto.unb64(m2.getString("n")))
                        l.write(LinkProto.obj("t" to "pair3", "pub" to LinkProto.b64(p.ownPub), "n" to LinkProto.b64(p.ownNonce)))
                        out("PAROWANIE z ${p.peerName}: kod ${LinkProto.pretty(p.code())} – potwierdź na telefonie")
                        l.write(LinkProto.obj("t" to "pair_ok"))
                        val r = l.read()
                        if (r?.optString("t") == "pair_ok") { keyFile.writeText(LinkProto.b64(p.key())); out("sparowano") } else out("parowanie: $r")
                        return@use
                    }
                    val k = LinkProto.unb64(keyFile.readText().trim())
                    val nR = LinkProto.nonce()
                    l.write(LinkProto.obj("t" to "auth", "id" to radioId, "n" to LinkProto.b64(nR)))
                    val a = l.read()!!
                    if (a.optString("t") == "err") { out("telefon odrzucił: $a"); Thread.sleep(5000); return@use }
                    val nT = LinkProto.unb64(a.getString("n"))
                    check(LinkProto.eq(LinkProto.unb64(a.getString("m")), SessionAuth.phoneProof(k, nR, nT))) { "zły dowód telefonu" }
                    l.write(LinkProto.obj("t" to "auth_ok", "m" to LinkProto.b64(SessionAuth.radioProof(k, nR, nT))))
                    val ch = SecureChannel(SessionAuth.sessionKey(k, nR, nT), radio = true)
                    out("POŁĄCZONO (sesja szyfrowana)")
                    s.soTimeout = 15_000
                    var lastSid = 0L
                    while (System.currentTimeMillis() < until) {
                        val f = try { l.read() } catch (_: java.net.SocketTimeoutException) { l.write(ch.seal(LinkProto.obj("t" to "ping"))); continue } ?: break
                        val m = ch.open(f)
                        when (m.optString("t")) {
                            "nav" -> {
                                out("NAV sid=${m.optLong("sid")} cel=${m.opt("dest")} m=${m.opt("m")} manewr=${m.opt("man")} eta=${m.opt("eta")}")
                                if (m.optLong("sid") != lastSid && m.has("dest")) { lastSid = m.optLong("sid"); l.write(ch.seal(LinkProto.obj("t" to "nav_ok", "dest" to m.getString("dest")))) }
                            }
                            "now" -> out("MUZYKA ${m.opt("app")}: ${m.opt("title")} – ${m.opt("artist")} play=${m.opt("play")} pos=${m.opt("pos")}/${m.opt("dur")} okładka=${m.optString("art").length} B")
                            "pong" -> {}
                            else -> out("inne: ${m.toString().take(200)}")
                        }
                    }
                }
            } catch (e: Exception) { out("połączenie: $e"); Thread.sleep(3000) }
        }
        out("koniec")
    }
}
