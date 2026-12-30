package io.legado.app.countdown.webdav

import org.junit.Assert.assertArrayEquals
import org.junit.Test
import java.io.ByteArrayInputStream

class WebDavClientTest {

    @Test
    fun `bounded reader accepts payload at the configured limit`() {
        val bytes = ByteArray(32) { it.toByte() }
        assertArrayEquals(bytes, WebDavClient.readBounded(ByteArrayInputStream(bytes), bytes.size))
    }

    @Test(expected = WebDavClient.WebDavException::class)
    fun `bounded reader rejects payload above the configured limit`() {
        val bytes = ByteArray(33) { it.toByte() }
        WebDavClient.readBounded(ByteArrayInputStream(bytes), 32)
    }
}
