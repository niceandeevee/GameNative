package app.gamenative.utils

import org.junit.Assert.assertTrue
import org.junit.Test

class ContainerUtilsVersionTest {
    @Test
    fun versionsCompareByTheirNumbers() {
        assertTrue(ContainerUtils.compareVersionParts("11.0-3-arm64ec", "11.0-2-arm64ec") > 0)
        assertTrue(ContainerUtils.compareVersionParts("11.0-2-arm64ec", "9.0-arm64ec") > 0)
        assertTrue(ContainerUtils.compareVersionParts("10.0-4-arm64ec", "10.0-2-arm64ec") > 0)
        assertTrue(ContainerUtils.compareVersionParts("11.0-arm64ec", "11.0-1-arm64ec") < 0)
        assertTrue(ContainerUtils.compareVersionParts("11.0-3-arm64ec", "11.0-3-arm64ec") == 0)
    }
}
