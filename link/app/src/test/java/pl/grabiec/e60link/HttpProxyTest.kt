package pl.grabiec.e60link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

class HttpProxyTest {
    /** Serwer „upstream”: echo po CONNECT albo odpowiedź HTTP z ścieżką żądania. */
    private fun upstream(http: Boolean): ServerSocket {
        val ss = ServerSocket(0)
        Thread {
            val s = ss.accept()
            s.use {
                val inp = it.getInputStream().bufferedReader()
                if (http) {
                    val first = inp.readLine()
                    while (inp.readLine()?.isNotEmpty() == true) {}
                    val body = "ok:$first"
                    it.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray())
                } else {
                    val line = inp.readLine()
                    it.getOutputStream().write("echo:$line\n".toByteArray())
                }
                it.getOutputStream().flush()
            }
        }.apply { isDaemon = true; start() }
        return ss
    }

    private fun proxy(allowAll: Boolean = true) = HttpProxy(0, { allowAll }).start()

    @Test fun connectTuneluje() {
        val up = upstream(http = false)
        val p = proxy()
        Socket().use { s ->
            s.soTimeout = 5000
            s.connect(InetSocketAddress("127.0.0.1", p.localPort))
            s.getOutputStream().write("CONNECT 127.0.0.1:${up.localPort} HTTP/1.1\r\nHost: x\r\n\r\n".toByteArray())
            val r = s.getInputStream().bufferedReader()
            assertTrue(r.readLine().contains("200"))
            assertEquals("", r.readLine())
            s.getOutputStream().write("ping\n".toByteArray())
            assertEquals("echo:ping", r.readLine())
        }
        p.stop()
    }

    @Test fun zwykleHttpZPelnymAdresem() {
        val up = upstream(http = true)
        val p = proxy()
        Socket().use { s ->
            s.soTimeout = 5000
            s.connect(InetSocketAddress("127.0.0.1", p.localPort))
            s.getOutputStream().write("GET http://127.0.0.1:${up.localPort}/a/b?c=1 HTTP/1.1\r\nHost: 127.0.0.1\r\nProxy-Connection: keep-alive\r\n\r\n".toByteArray())
            val all = s.getInputStream().readBytes().decodeToString()
            assertTrue(all, all.endsWith("ok:GET /a/b?c=1 HTTP/1.1"))
        }
        p.stop()
    }

    @Test fun obcyAdresOdrzucony() {
        val p = proxy(allowAll = false)
        Socket().use { s ->
            s.soTimeout = 3000
            s.connect(InetSocketAddress("127.0.0.1", p.localPort))
            s.getOutputStream().write("CONNECT example.com:443 HTTP/1.1\r\n\r\n".toByteArray())
            assertEquals(-1, try { s.getInputStream().read() } catch (_: Exception) { -1 })
        }
        p.stop()
    }
}
