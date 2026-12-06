package pl.grabiec.e60link

import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URI

/**
 * Internet dla radia przez telefon, gdy radio stoi na własnej sieci Wi-Fi (CarNet): proste proxy HTTP –
 * CONNECT host:port (HTTPS, czyli prawie wszystko) i zwykłe żądania z pełnym adresem (http://…). Ruch wychodzi
 * domyślną siecią telefonu (komórkowa – sieć radia jest bez internetu, Android jej nie wybiera).
 * Wpuszcza tylko adresy z [allow] (radio z bieżącej sesji BMW Link). Bez zależności od Androida – testy JVM.
 */
class HttpProxy(private val port: Int, private val allow: (InetAddress) -> Boolean, private val log: (String) -> Unit = {}) {
    @Volatile private var server: ServerSocket? = null

    fun start(): HttpProxy {
        if (server != null) return this
        val ss = ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(port)) }
        server = ss
        Thread({
            while (!ss.isClosed) {
                val s = try { ss.accept() } catch (_: SocketException) { break } catch (_: Exception) { continue }
                if (!allow(s.inetAddress)) { try { s.close() } catch (_: Exception) {}; continue }
                Thread({ serve(s) }, "e60link-proxy").apply { isDaemon = true; start() }
            }
        }, "e60link-proxy-accept").apply { isDaemon = true; start() }
        return this
    }

    fun stop() { try { server?.close() } catch (_: Exception) {}; server = null }

    val localPort get() = server?.localPort ?: -1

    private fun serve(client: Socket) {
        client.use { c ->
            try {
                c.soTimeout = 30_000
                val inp = c.getInputStream()
                val head = readHead(inp) ?: return
                val lines = head.split("\r\n")
                val parts = lines.first().split(" ")
                if (parts.size < 3) return
                val (method, target, version) = Triple(parts[0], parts[1], parts[2])
                val out = c.getOutputStream()
                if (method.equals("CONNECT", true)) {
                    val hp = target.split(":")
                    val up = Socket().apply { connect(InetSocketAddress(hp[0], hp.getOrNull(1)?.toIntOrNull() ?: 443), 10_000) }
                    up.use {
                        out.write("HTTP/1.1 200 Connection established\r\n\r\n".toByteArray()); out.flush()
                        c.soTimeout = 0
                        pump(c, up)
                    }
                } else {
                    val u = URI(target)
                    val host = u.host ?: return
                    val up = Socket().apply { connect(InetSocketAddress(host, if (u.port > 0) u.port else 80), 10_000) }
                    up.use {
                        val path = (u.rawPath?.ifEmpty { "/" } ?: "/") + (u.rawQuery?.let { "?$it" } ?: "")
                        val sb = StringBuilder("$method $path $version\r\n")
                        lines.drop(1).filter { it.isNotEmpty() && !it.startsWith("Proxy-", true) }.forEach { sb.append(it).append("\r\n") }
                        sb.append("\r\n")
                        it.getOutputStream().apply { write(sb.toString().toByteArray()); flush() }
                        c.soTimeout = 0
                        pump(c, up)
                    }
                }
            } catch (e: Exception) { log("proxy: $e") }
        }
    }

    /** Nagłówek do pustej linii (bez czytania treści – resztę przepuszcza pump). */
    private fun readHead(inp: InputStream): String? {
        val b = StringBuilder()
        while (b.length < 16 * 1024) {
            val ch = inp.read()
            if (ch < 0) return null
            b.append(ch.toChar())
            if (b.endsWith("\r\n\r\n")) return b.substring(0, b.length - 4)
        }
        return null
    }

    private fun pump(a: Socket, b: Socket) {
        val t = Thread({ copy(b.getInputStream(), a.getOutputStream()); try { a.shutdownOutput() } catch (_: Exception) {} }, "e60link-proxy-down")
            .apply { isDaemon = true; start() }
        copy(a.getInputStream(), b.getOutputStream()); try { b.shutdownOutput() } catch (_: Exception) {}
        t.join()
    }

    private fun copy(i: InputStream, o: OutputStream) {
        val buf = ByteArray(32 * 1024)
        try { while (true) { val n = i.read(buf); if (n < 0) break; o.write(buf, 0, n); o.flush() } } catch (_: Exception) {}
    }

    companion object { const val PORT = 8761 }
}
