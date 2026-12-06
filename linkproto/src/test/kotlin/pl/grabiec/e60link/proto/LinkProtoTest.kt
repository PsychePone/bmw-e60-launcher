package pl.grabiec.e60link.proto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LinkProtoTest {
    private fun pair(): Pair<Pairing, Pairing> {
        val r = Pairing(radio = true, ownId = "radio-1")
        val t = Pairing(radio = false, ownId = "tel-1")
        t.onCommit("radio-1", "BMW E60", r.commit())
        r.onPhoneKey("tel-1", "POCO", t.ownPub, t.ownNonce)
        assertTrue(t.onRadioReveal(r.ownPub, r.ownNonce))
        return r to t
    }

    @Test fun parowanieDajeTenSamKodIKlucz() {
        val (r, t) = pair()
        assertEquals(6, r.code().length)
        assertEquals(r.code(), t.code())
        assertArrayEquals(r.key(), t.key())
    }

    @Test fun podmianaKluczaRadiaWykryta() {
        val r = Pairing(radio = true, ownId = "radio-1")
        val m = Pairing(radio = true, ownId = "radio-1")   // pośrednik z innym kluczem
        val t = Pairing(radio = false, ownId = "tel-1")
        t.onCommit("radio-1", "BMW E60", r.commit())
        assertFalse(t.onRadioReveal(m.ownPub, m.ownNonce))
    }

    @Test fun posrednikDajeInnyKod() {
        // pośrednik parujący się osobno z radiem i z telefonem – kody na ekranach się różnią
        val r = Pairing(true, "radio-1"); val mT = Pairing(false, "tel-1")
        mT.onCommit("radio-1", "x", r.commit()); r.onPhoneKey("tel-1", "x", mT.ownPub, mT.ownNonce); mT.onRadioReveal(r.ownPub, r.ownNonce)
        val mR = Pairing(true, "radio-1"); val t = Pairing(false, "tel-1")
        t.onCommit("radio-1", "x", mR.commit()); mR.onPhoneKey("tel-1", "x", t.ownPub, t.ownNonce); t.onRadioReveal(mR.ownPub, mR.ownNonce)
        assertNotEquals(r.code(), t.code())
    }

    @Test fun sesjaSzyfrujeIOdrzucaPowtorzenie() {
        val (r, t) = pair()
        val nR = LinkProto.nonce(); val nT = LinkProto.nonce()
        val k = r.key()
        assertArrayEquals(SessionAuth.phoneProof(k, nR, nT), SessionAuth.phoneProof(t.key(), nR, nT))
        val radio = SecureChannel(SessionAuth.sessionKey(k, nR, nT), radio = true)
        val tel = SecureChannel(SessionAuth.sessionKey(t.key(), nR, nT), radio = false)
        val f1 = tel.seal(LinkProto.obj("t" to "nav", "dest" to "Kwiatowa 7"))
        assertFalse(f1.toString().contains("Kwiatowa"))
        assertEquals("Kwiatowa 7", radio.open(f1).getString("dest"))
        try { radio.open(f1); fail("powtórzenie przyjęte") } catch (_: IllegalArgumentException) {}
        val back = radio.seal(LinkProto.obj("t" to "cmd", "a" to "next"))
        assertEquals("next", tel.open(back).getString("a"))
        // wiadomość radia nie przejdzie jako wiadomość telefonu (inny kierunek w IV)
        try { radio.open(radio.seal(LinkProto.obj("t" to "x"))); fail("odbicie przyjęte") } catch (_: Exception) {}
    }

    @Test fun kodZZerami() {
        assertEquals("482 913", LinkProto.pretty("482913"))
        repeat(50) { val (r, _) = pair(); assertTrue(r.code().matches(Regex("\\d{6}"))) }
    }

    @Test fun p2pCreds() {
        val k = ByteArray(32) { it.toByte() }
        assertEquals("DIRECT-E6-BMW A1B2", SessionAuth.p2pName("a1b21234-aaaa"))
        assertTrue(SessionAuth.p2pName("a1b21234-aaaa").matches(Regex("^DIRECT-[a-zA-Z0-9]{2}.*")))
        assertEquals(SessionAuth.p2pPass(k), SessionAuth.p2pPass(k.copyOf()))
        assertEquals(16, SessionAuth.p2pPass(k).length)
        assertNotEquals(SessionAuth.p2pPass(k), SessionAuth.p2pPass(ByteArray(32)))
    }
}
