package com.winlator.inputcontrols

import com.winlator.widget.InputControlsView
import com.winlator.widget.TouchpadView
import com.winlator.xserver.XServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
class ControlElementTest {
    @Test
    fun `continued upward trackpad movement emits complete wheel pulses`() {
        assertTrackpadWheelPulses(Binding.MOUSE_SCROLL_UP, 0, -2f)
    }

    @Test
    fun `continued downward trackpad movement emits complete wheel pulses`() {
        assertTrackpadWheelPulses(Binding.MOUSE_SCROLL_DOWN, 2, 2f)
    }

    private fun assertTrackpadWheelPulses(binding: Binding, direction: Int, dy: Float) {
        val view = mock<InputControlsView>()
        val touchpad = mock<TouchpadView>()
        val events = mutableListOf<Pair<Binding, Boolean>>()
        whenever(view.snappingSize).thenReturn(10)
        whenever(view.touchpadView).thenReturn(touchpad)
        whenever(touchpad.computeDeltaPoint(any(), any(), any(), any())).thenReturn(
            floatArrayOf(0f, 0f),
            floatArrayOf(0f, dy),
        )
        doAnswer { invocation ->
            events += invocation.getArgument<Binding>(0) to invocation.getArgument<Boolean>(1)
            null
        }.whenever(view).handleInputEvent(any<Binding>(), any(), any())
        val element = ControlElement(view).apply {
            setType(ControlElement.Type.TRACKPAD)
            setX(100)
            setY(100)
            setBinding(Binding.NONE)
            setBindingAt(direction, binding)
        }

        assertTrue(element.handleTouchDown(1, 100f, 100f))
        assertTrue(events.isEmpty())
        repeat(3) { step ->
            assertTrue(element.handleTouchMove(1, 100f, 100f + (step + 1) * dy))
            assertEquals(
                "$binding movement ${step + 1}",
                listOf(binding to true, binding to false),
                events,
            )
            assertFalse(ReflectionHelpers.getField<BooleanArray>(element, "states")[direction])
            events.clear()
        }
    }

    @Test
    fun `fast cursor speed accelerates a trackpad move it pushes past the threshold`() {
        // 4 px at speed 2 moves the cursor 8 px, past the 6 px threshold: 4 * 2 * 1.5
        assertTrackpadCursorMove(cursorSpeed = 2f, dx = 4f, expectedDx = 12)
    }

    @Test
    fun `slow cursor speed does not accelerate a trackpad move it keeps under the threshold`() {
        // 8 px at speed 0.5 moves the cursor 4 px, under the 6 px threshold
        assertTrackpadCursorMove(cursorSpeed = 0.5f, dx = 8f, expectedDx = 4)
    }

    private fun assertTrackpadCursorMove(cursorSpeed: Float, dx: Float, expectedDx: Int) {
        val view = mock<InputControlsView>()
        val touchpad = mock<TouchpadView>()
        val xServer = mock<XServer>()
        val profile = mock<ControlsProfile>()
        whenever(view.snappingSize).thenReturn(10)
        whenever(view.touchpadView).thenReturn(touchpad)
        whenever(view.xServer).thenReturn(xServer)
        whenever(view.profile).thenReturn(profile)
        whenever(profile.cursorSpeed).thenReturn(cursorSpeed)
        whenever(touchpad.computeDeltaPoint(any(), any(), any(), any())).thenReturn(
            floatArrayOf(0f, 0f),
            floatArrayOf(dx, 0f),
        )
        val element = ControlElement(view).apply {
            setType(ControlElement.Type.TRACKPAD)
            setX(100)
            setY(100)
        }

        assertTrue(element.handleTouchDown(1, 100f, 100f))
        assertTrue(element.handleTouchMove(1, 100f, 100f))

        verify(xServer).injectPointerMoveDelta(expectedDx, 0)
    }
}
