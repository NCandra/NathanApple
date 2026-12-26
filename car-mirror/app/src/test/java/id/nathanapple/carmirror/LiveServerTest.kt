package id.nathanapple.carmirror

import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveServerTest {
    private var accept = true
    private val server = LiveServer(0, "secret", "<p>page</p>", { accept }, {})

    @After fun stop() = server.close()

    private fun get(target: String) =
        (URL("http://127.0.0.1:${server.port}$target").openConnection() as HttpURLConnection).apply { readTimeout = 9000 }

    @Test fun needsTheSecret() {
        server.publish(byteArrayOf(1))
        listOf("/", "/?k=", "/?k=wrong", "/frame?after=0", "/frame?k=secre").forEach {
            assertEquals(it, 404, get(it).responseCode)
        }
        assertFalse(server.watched())
    }

    @Test fun servesPageAndLatestFrame() {
        assertEquals("<p>page</p>", get("/?k=secret").inputStream.reader().readText())
        server.publish(byteArrayOf(1))
        server.publish(byteArrayOf(2, 3))
        val reply = get("/frame?k=secret&after=0")
        assertArrayEquals(byteArrayOf(2, 3), reply.inputStream.readBytes())
        assertEquals("2", reply.getHeaderField("X-Frame"))
        assertTrue(server.watched())
    }

    @Test fun waitsForANewFrame() {
        server.publish(byteArrayOf(1))
        thread { Thread.sleep(300); server.publish(byteArrayOf(9)) }
        assertArrayEquals(byteArrayOf(9), get("/frame?k=secret&after=1").inputStream.readBytes())
    }

    @Test fun nothingNewOrClearedGivesNoContent() {
        server.publish(byteArrayOf(1))
        server.clear()
        assertEquals(204, get("/frame?k=secret&after=0").responseCode)
    }

    @Test fun refusesOtherNetworks() {
        accept = false
        assertThrows(java.io.IOException::class.java) { get("/?k=secret").responseCode }
    }
}
