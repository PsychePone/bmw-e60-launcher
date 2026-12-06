package pl.grabiec.e60launcher

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

/** Historia połączeń – parsowanie wyjścia `content query` (dostawca callRec, docs/13). */
class PhoneRecentsHaikuTest {
    private val today = LocalDate.of(2026, 11, 23)
    private fun parse(out: String) = Phone.parseRecents(out, today)
    private fun one(vararg kv: String) = parse("Row: 0 " + kv.joinToString(", ")).single()

    @Test fun realistyczneWiersze() {
        val out = """
            Row: 0 name=Kasia, num=+48501222333, date=2026-11-23, time=14:32:10, calltype=1, timeDetail=20261123143210
            Row: 1 name=NULL, num=+48600111222, date=2026-11-23, time=09:05:44, calltype=4, timeDetail=20261123090544
            Row: 2 name=Tata, num=+48220000000, date=2026-11-22, time=20:10:00, calltype=3, timeDetail=20261122201000
            Row: 3 name=Jan Kowalski, num=+48530000111, date=2026-11-05, time=07:15:00, calltype=1, timeDetail=20261105071500
        """.trimIndent()
        assertEquals(
            listOf(
                Phone.Call("Kasia", "+48501222333", Phone.CallType.IN, "14:32", "20261123143210"),
                Phone.Call("", "+48600111222", Phone.CallType.MISSED, "09:05", "20261123090544"),
                Phone.Call("Tata", "+48220000000", Phone.CallType.OUT, "wczoraj", "20261122201000"),
                Phone.Call("Jan Kowalski", "+48530000111", Phone.CallType.IN, "05.11", "20261105071500"),
            ),
            parse(out),
        )
    }

    @Test fun typyPolaczen() {
        val base = arrayOf("name=Kasia", "num=1", "date=2026-11-23", "time=10:00:00", "timeDetail=x")
        assertEquals(Phone.CallType.IN, one(*base, "calltype=1").type)
        assertEquals(Phone.CallType.OUT, one(*base, "calltype=3").type)
        assertEquals(Phone.CallType.MISSED, one(*base, "calltype=4").type)
        assertEquals(Phone.CallType.IN, one(*base, "calltype=2").type)   // nieznany kod -> IN
        assertEquals(Phone.CallType.IN, one("name=Kasia", "num=1").type) // brak calltype -> IN
    }

    @Test fun pustaNazwa() {
        assertEquals("", one("name=NULL", "num=+48600111222", "date=2026-11-23", "time=09:05:44", "calltype=4", "timeDetail=x").name)
        assertEquals("", one("num=+48600111222", "date=2026-11-23", "time=09:05:44", "calltype=1", "timeDetail=x").name)
        assertEquals("+48600111222", one("name=NULL", "num=+48600111222", "date=2026-11-23", "time=09:05:44", "calltype=1", "timeDetail=x").num)
    }

    @Test fun pusteWejscie() {
        assertEquals(emptyList<Phone.Call>(), parse(""))
        assertEquals(emptyList<Phone.Call>(), parse("No result found."))
    }

    @Test fun dzisiaj() {
        assertEquals("14:32", one("name=A", "num=1", "date=2026-11-23", "time=14:32:10", "calltype=1", "timeDetail=x").time)
    }

    @Test fun wczoraj() {
        assertEquals("wczoraj", one("name=A", "num=1", "date=2026-11-22", "time=20:10:00", "calltype=1", "timeDetail=x").time)
    }

    @Test fun starszaData() {
        assertEquals("20.11", one("name=A", "num=1", "date=2026-11-20", "time=20:10:00", "calltype=1", "timeDetail=x").time)
        assertEquals("05.11", one("name=A", "num=1", "date=2026-11-05", "time=07:15:00", "calltype=1", "timeDetail=x").time)
    }

    @Test fun brakDaty() {
        // bez pola date albo z datą nieparsowalną czas zostaje surowy (bez obcinania do 5 znaków)
        assertEquals("14:32:10", one("name=A", "num=1", "time=14:32:10", "calltype=1", "timeDetail=x").time)
        assertEquals("14:32:10", one("name=A", "num=1", "date=23.11.2026", "time=14:32:10", "calltype=1", "timeDetail=x").time)
    }

    @Test fun wierszBezPrefiksuRow() {
        val out = "  Row: 0 name=A, num=1, date=2026-11-23, time=10:00:00, calltype=1, timeDetail=x\n" +
            "Error: no provider\n" +
            "name=B, num=2, date=2026-11-23, time=10:00:00, calltype=1, timeDetail=x"
        assertEquals(emptyList<Phone.Call>(), parse(out))
    }

    @Test fun limitPiecidziesieciu() {
        val out = (0 until 60).joinToString("\n") {
            "Row: $it name=N$it, num=+4800$it, date=2026-11-23, time=10:00:00, calltype=1, timeDetail=x$it"
        }
        assertEquals(50, parse(out).size)
        assertEquals("N49", parse(out)[49].name)
    }

    @Test fun sortKeyZTimeDetail() {
        assertEquals("20261123143210", one("name=A", "num=1", "date=2026-11-23", "time=14:32:10", "calltype=1", "timeDetail=20261123143210").sortKey)
        assertEquals("", one("name=A", "num=1", "date=2026-11-23", "time=14:32:10", "calltype=1").sortKey)
    }
}
