package com.winlator.xserver

import android.app.Application
import com.winlator.xconnector.XInputStream
import com.winlator.xconnector.XOutputStream
import com.winlator.xconnector.XStreamLock
import com.winlator.xserver.extensions.XCMiscExtension
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], shadows = [InputDeviceManagerButtonReleaseTest.HeadlessDrawable::class])
class XCMiscExtensionTest {
    private val server = XServer(ScreenInfo(640, 480), false)
    private val output = object : XOutputStream(4096) {
        init {
            setByteOrder(ByteOrder.LITTLE_ENDIAN)
        }

        override fun lock(): XStreamLock = XStreamLock {}
    }
    private val client = XClient(server, null, output)
    private val base = client.resourceIDBase
    private val mask = server.resourceIDs.idMask

    private fun context(id: Int) {
        server.graphicsContextManager.createGraphicsContext(id, server.windowManager.rootWindow.content)
    }

    @Test
    fun `a client that used up its ids gets the ones it freed`() {
        context(base + 1)
        context(base + 1000)
        context(base + mask)
        val extension = server.getExtensionByName("XC-MISC") as XCMiscExtension
        client.setRequestData(1)
        extension.handleRequest(client, XInputStream(0), output)

        assertEquals(32, output.buffer.position())
        assertEquals(1, output.buffer.get(0).toInt())
        assertEquals(0, output.buffer.getInt(4))
        assertEquals(base + 1001, output.buffer.getInt(8))
        assertEquals(mask - 1001, output.buffer.getInt(12))
        assertTrue(client.isValidResourceId(output.buffer.getInt(8) + output.buffer.getInt(12) - 1))
    }

    @Test
    fun `ids of other clients don't matter and none left is count zero`() {
        val others = intArrayOf(base - 5, base + mask + 1)
        assertArrayEquals(intArrayOf(base + 1, mask), ResourceIDs.longestFree(base, mask, others))
        assertArrayEquals(intArrayOf(0, 0), ResourceIDs.longestFree(4, 3, intArrayOf(5, 6, 7)))
        assertArrayEquals(intArrayOf(6, 1), ResourceIDs.longestFree(4, 3, intArrayOf(5, 7)))
    }
}
