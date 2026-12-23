package app.gamenative.powercontrol

import org.junit.Assert.assertEquals
import org.junit.Test

class GameThreadPriorityTest {
    private val nice = mutableMapOf(1 to 0, 2 to 5, 3 to -10, 4 to 0)
    private val boost = GameThreadPriority(
        read = { nice[it] ?: throw IllegalArgumentException("gone") },
        write = { tid, value -> nice[tid] = value },
    )

    @Test
    fun raisesTheBusiestAndRestoresTheRest() {
        boost.update(intArrayOf(1, 2, 3), nice)
        assertEquals(mapOf(1 to -4, 2 to -4, 3 to -10, 4 to 0), nice)
        boost.update(intArrayOf(4), nice)
        assertEquals(mapOf(1 to 0, 2 to 5, 3 to -10, 4 to -4), nice)
        boost.clear()
        assertEquals(0, nice[4])
    }

    @Test
    fun keepsAPriorityTheGameSetItself() {
        boost.update(intArrayOf(1), nice)
        nice[1] = 7
        boost.clear()
        assertEquals(7, nice[1])
    }

    @Test
    fun ignoresThreadsThatAreGoneOrRefused() {
        boost.update(intArrayOf(1, 99), nice)
        nice.remove(1)
        boost.update(intArrayOf(), nice)
        GameThreadPriority(read = { 0 }, write = { _, _ -> throw SecurityException() }).run {
            update(intArrayOf(1), mapOf(1 to 0))
            clear()
        }
    }

    @Test
    fun threadsStartedByARaisedThreadGoBackToNormal() {
        nice[5] = -4 // its own, from before anything was raised
        boost.update(intArrayOf(1), nice)
        nice[6] = -4
        nice[7] = -4
        boost.update(intArrayOf(1, 7), nice)
        assertEquals(listOf(-4, -4, 0, -4), listOf(1, 5, 6, 7).map { nice[it] })
        boost.update(intArrayOf(1), nice)
        assertEquals(0, nice[7])
        nice[2] = -4 // set by the game later on
        boost.update(intArrayOf(1), nice)
        assertEquals(-4, nice[2])
    }
}
