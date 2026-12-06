package app.gamenative.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmulatorVersionMigrationTest {
    @Test
    fun onlyArm64ecWineIsSupported() {
        assertTrue(EmulatorVersionMigration.isSupportedWine("proton-11.0-2-arm64ec-13"))
        assertTrue(EmulatorVersionMigration.isSupportedWine("proton-9.0-arm64ec"))
        assertTrue(EmulatorVersionMigration.isSupportedWine("Proton-10.0-ARM64EC-2"))
        assertFalse(EmulatorVersionMigration.isSupportedWine("proton-9.0-x86_64"))
        assertFalse(EmulatorVersionMigration.isSupportedWine("wine-9.2-x86_64"))
        assertFalse(EmulatorVersionMigration.isSupportedWine(""))
        assertFalse(EmulatorVersionMigration.isSupportedWine(null))
    }
}
