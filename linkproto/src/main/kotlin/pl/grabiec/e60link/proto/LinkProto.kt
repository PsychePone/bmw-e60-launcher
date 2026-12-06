package pl.grabiec.e60link.proto

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/*
 * E60 Link – wspólny protokół radia (launcher) i telefonu (aplikacja E60 Link), docs/14-e60-link.md.
 *
 * Transport: TCP, jedna wiadomość JSON w linii (UTF-8). Telefon = serwer na porcie [PORT] (jest bramą hotspotu, radio
 * zna jego adres z DHCP), radio = klient.
 *
 * Parowanie (raz, tylko gdy na telefonie otwarty ekran parowania) – jak Bluetooth SSP „numeric comparison”
 * z zobowiązaniem, żeby pośrednik w sieci nie mógł dobrać kluczy pod 6 cyfr:
 *   radio → {t:pair1, id, name, commit = SHA-256(pubR ‖ nR)}
 *   tel.  → {t:pair2, id, name, pub = pubT, n = nT}
 *   radio → {t:pair3, pub = pubR, n = nR}              (telefon sprawdza zobowiązanie)
 *   obie strony: kod = SHA-256(pubR ‖ pubT ‖ nR ‖ nT) → 6 cyfr, klucz = HMAC(ECDH, „e60link-key” ‖ idR ‖ idT);
 *   użytkownik porównuje kod na obu ekranach i klika „Paruj” → {t:pair_ok} w obie strony (albo {t:pair_no}).
 *
 * Sesja (sparowani): radio → {t:auth, id, n = nR}; tel. → {t:auth, n = nT, m = HMAC(k, „T” ‖ nR ‖ nT)};
 * radio → {t:auth_ok, m = HMAC(k, „R” ‖ nT ‖ nR)}; klucz sesji = HMAC(k, „S” ‖ nR ‖ nT). Dalej każda wiadomość to
 * {c: licznik, x: AES-GCM(klucz sesji, IV = kierunek ‖ licznik)} – poufne, z ochroną przed podmianą i powtórzeniem.
 */
object LinkProto {
    const val PORT = 8760
    const val VERSION = 1
    private val rnd = SecureRandom()
    private val b64e = Base64.getEncoder()
    private val b64d = Base64.getDecoder()

    fun b64(b: ByteArray): String = b64e.encodeToString(b)
    fun unb64(s: String): ByteArray = b64d.decode(s)

    fun nonce(n: Int = 16) = ByteArray(n).also { rnd.nextBytes(it) }

    fun newKeyPair(): KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    fun pub(kp: KeyPair): ByteArray = kp.public.encoded
    fun pubFrom(b: ByteArray): PublicKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(b))

    fun sha256(vararg parts: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").run { parts.forEach { update(it) }; digest() }

    fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); parts.forEach { update(it) }; doFinal() }

    fun ecdh(own: KeyPair, peerPub: ByteArray): ByteArray =
        KeyAgreement.getInstance("ECDH").run { init(own.private); doPhase(pubFrom(peerPub), true); generateSecret() }

    /** 6 cyfr do porównania na obu ekranach (z zerami z przodu). */
    fun sas(pubR: ByteArray, pubT: ByteArray, nR: ByteArray, nT: ByteArray): String {
        val h = sha256(pubR, pubT, nR, nT)
        val v = ((h[0].toLong() and 0xFF) shl 24 or ((h[1].toLong() and 0xFF) shl 16) or ((h[2].toLong() and 0xFF) shl 8) or (h[3].toLong() and 0xFF)) % 1_000_000
        return v.toString().padStart(6, '0')
    }

    /** „482913” → „482 913”. */
    fun pretty(code: String) = if (code.length == 6) code.substring(0, 3) + " " + code.substring(3) else code

    fun pairKey(shared: ByteArray, radioId: String, phoneId: String): ByteArray =
        hmac(shared, "e60link-key".toByteArray(), radioId.toByteArray(), phoneId.toByteArray())

    fun eq(a: ByteArray, b: ByteArray) = MessageDigest.isEqual(a, b)

    fun obj(vararg kv: Pair<String, Any?>) = JSONObject().apply { kv.forEach { (k, v) -> if (v != null) put(k, v) } }
}

/** Linie JSON przez gniazdo; czytanie z limitem długości (okładki ~100 kB w base64). */
class LineIO(input: InputStream, private val out: OutputStream) {
    private val rd = BufferedReader(InputStreamReader(input, Charsets.UTF_8), 64 * 1024)

    fun read(): JSONObject? {
        val line = rd.readLine() ?: return null
        require(line.length <= MAX_LINE) { "za długa wiadomość: ${line.length}" }
        return JSONObject(line)
    }

    @Synchronized fun write(o: JSONObject) {
        out.write((o.toString() + "\n").toByteArray(Charsets.UTF_8))
        out.flush()
    }

    companion object { const val MAX_LINE = 1_000_000 }
}

/**
 * Zaszyfrowany kanał po uwierzytelnieniu. `radio` = strona radia (kierunek w IV: radio 'R', telefon 'T').
 * Licznik odbioru musi rosnąć – powtórzona albo stara wiadomość jest odrzucana.
 */
class SecureChannel(sessionKey: ByteArray, private val radio: Boolean) {
    private val key = SecretKeySpec(sessionKey.copyOf(32), "AES")
    private var sendCtr = 0L
    private var recvCtr = 0L

    private fun iv(dirRadio: Boolean, ctr: Long): ByteArray {
        val b = ByteArray(12)
        b[0] = if (dirRadio) 'R'.code.toByte() else 'T'.code.toByte()
        for (i in 0 until 8) b[11 - i] = (ctr ushr (8 * i)).toByte()
        return b
    }

    @Synchronized fun seal(msg: JSONObject): JSONObject {
        val c = ++sendCtr
        val ci = Cipher.getInstance("AES/GCM/NoPadding")
        ci.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv(radio, c)))
        return LinkProto.obj("c" to c, "x" to LinkProto.b64(ci.doFinal(msg.toString().toByteArray(Charsets.UTF_8))))
    }

    /** Odszyfrowuje wiadomość od drugiej strony; wyjątek przy podmianie, powtórzeniu albo złym kluczu. */
    @Synchronized fun open(frame: JSONObject): JSONObject {
        val c = frame.getLong("c")
        require(c > recvCtr) { "powtórzona wiadomość ($c ≤ $recvCtr)" }
        val ci = Cipher.getInstance("AES/GCM/NoPadding")
        ci.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv(!radio, c)))
        val plain = ci.doFinal(LinkProto.unb64(frame.getString("x")))
        recvCtr = c
        return JSONObject(String(plain, Charsets.UTF_8))
    }
}

/** Stan parowania jednej strony (kroki z opisu [LinkProto]). */
class Pairing(val radio: Boolean, val ownId: String) {
    val kp: KeyPair = LinkProto.newKeyPair()
    val ownPub: ByteArray = LinkProto.pub(kp)
    val ownNonce: ByteArray = LinkProto.nonce()
    var peerId: String = ""
    var peerName: String = ""
    private var peerCommit: ByteArray? = null
    private var peerPub: ByteArray? = null
    private var peerNonce: ByteArray? = null

    /** Radio: zobowiązanie do wysłania w pair1. */
    fun commit(): ByteArray = LinkProto.sha256(ownPub, ownNonce)

    /** Telefon: zapamiętuje zobowiązanie radia z pair1. */
    fun onCommit(peerId: String, peerName: String, commit: ByteArray) { this.peerId = peerId; this.peerName = peerName; peerCommit = commit }

    /** Radio: klucz i nonce telefonu z pair2. */
    fun onPhoneKey(peerId: String, peerName: String, pub: ByteArray, n: ByteArray) { this.peerId = peerId; this.peerName = peerName; peerPub = pub; peerNonce = n }

    /** Telefon: klucz i nonce radia z pair3; false = niezgodne z zobowiązaniem (atak albo błąd). */
    fun onRadioReveal(pub: ByteArray, n: ByteArray): Boolean {
        val c = peerCommit ?: return false
        if (!LinkProto.eq(c, LinkProto.sha256(pub, n))) return false
        peerPub = pub; peerNonce = n
        return true
    }

    private fun pubR() = if (radio) ownPub else peerPub!!
    private fun pubT() = if (radio) peerPub!! else ownPub
    private fun nR() = if (radio) ownNonce else peerNonce!!
    private fun nT() = if (radio) peerNonce!! else ownNonce

    fun code(): String = LinkProto.sas(pubR(), pubT(), nR(), nT())

    fun key(): ByteArray {
        val shared = LinkProto.ecdh(kp, peerPub!!)
        return if (radio) LinkProto.pairKey(shared, ownId, peerId) else LinkProto.pairKey(shared, peerId, ownId)
    }
}

/** Uwierzytelnienie sesji kluczem z parowania. */
object SessionAuth {
    fun phoneProof(k: ByteArray, nR: ByteArray, nT: ByteArray) = LinkProto.hmac(k, "T".toByteArray(), nR, nT)
    fun radioProof(k: ByteArray, nR: ByteArray, nT: ByteArray) = LinkProto.hmac(k, "R".toByteArray(), nT, nR)
    fun sessionKey(k: ByteArray, nR: ByteArray, nT: ByteArray) = LinkProto.hmac(k, "S".toByteArray(), nR, nT)

    /**
     * Grupa Wi-Fi Direct radia (docs/14 „Wi-Fi – analiza”): nazwa z id radia, hasło z klucza parowania – telefon
     * zna oba bez żadnej wymiany, a obcy bez klucza nie dołączy. Nazwa musi zaczynać się od „DIRECT-xy”.
     */
    fun p2pName(radioId: String) = "DIRECT-E6-BMW " + radioId.filter { it.isLetterOrDigit() }.take(4).uppercase()
    fun p2pPass(k: ByteArray): String {
        val h = LinkProto.hmac(k, "P2P".toByteArray())
        val abc = "abcdefghjkmnpqrstuvwxyz23456789"
        return (0 until 16).map { abc[(h[it].toInt() and 0xff) % abc.length] }.joinToString("")
    }
}
