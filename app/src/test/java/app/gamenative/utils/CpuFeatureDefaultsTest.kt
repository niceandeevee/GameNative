package app.gamenative.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CpuFeatureDefaultsTest {
    @Test
    fun armv86CpuIsDetected() {
        val cpuinfo = "processor\t: 0\nBogoMIPS\t: 38.40\n" +
            "Features\t: fp asimd evtstrm aes pmull sha1 sha2 crc32 atomics fphp asimdhp cpuid asimdrdm jscvt fcma " +
            "lrcpc dcpop sha3 sm3 sm4 asimddp sha512 asimdfhm dit uscat ilrcpc flagm ssbs sb paca pacg dcpodp " +
            "flagm2 frint i8mm bf16 bti\nCPU implementer\t: 0x41\n"
        assertTrue(ContainerUtils.supportsArmv86(cpuinfo))
    }

    @Test
    fun olderCpuIsRejected() {
        val cpuinfo = "Features\t: fp asimd evtstrm aes pmull sha1 sha2 crc32 atomics fphp asimdhp cpuid asimdrdm lrcpc dcpop asimddp\n"
        assertFalse(ContainerUtils.supportsArmv86(cpuinfo))
    }

    @Test
    fun missingOrUnreadableCpuinfoIsRejected() {
        assertFalse(ContainerUtils.supportsArmv86(null))
        assertFalse(ContainerUtils.supportsArmv86("processor\t: 0\n"))
    }
}
