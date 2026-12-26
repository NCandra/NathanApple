package id.nathanapple.carmirror.briefing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class UpdatesTest {
    private val a = Update("A", "1")
    private val b = Update("B", "2")
    private val c = Update("C", "3")

    @Test fun parsesQuotesHeaderAndBlankRows() = assertEquals(
        listOf(Update("Sales, today", "Up \"4%\"\nagain"), Update("Only title", "")),
        parseUpdates("\uFEFFTitle,Text\r\n\"Sales, today\",\"Up \"\"4%\"\"\nagain\"\r\n,\r\n\r\nOnly title"),
    )

    @Test fun rejectsLoginPage() {
        assertThrows(IllegalArgumentException::class.java) { parseUpdates("\n<!DOCTYPE html>") }
    }

    @Test fun emptyFile() = assertEquals(emptyList<Update>(), parseUpdates(""))

    @Test fun readsOnlyNewOrChangedUpdatesAfterRefresh() {
        val list = Playlist().apply { load(listOf(a, b)) }
        assertEquals(listOf(a, b, null), List(3) { list.advance() })
        val changed = Update("A", "9")
        list.load(listOf(changed, b, c))
        assertEquals(listOf(changed, c, null), List(3) { list.advance() })
    }

    @Test fun jumpingContinuesFromThere() {
        val list = Playlist().apply { load(listOf(a, b, c)) }
        assertEquals(b, list.jumpTo(1))
        assertEquals(1, list.currentIndex())
        assertEquals(c, list.advance())
        assertNull(list.jumpTo(3))
        assertEquals(a, list.jumpTo(0))
        assertEquals(b, list.advance())
    }
}
