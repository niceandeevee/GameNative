package com.winlator.core

import java.io.File
import java.io.RandomAccessFile
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WineImageCacheTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun file(dir: File, name: String, ageDays: Long, bytes: Long = 1) = File(dir, name).apply {
        RandomAccessFile(this, "rw").use { it.setLength(bytes) }
        setLastModified(System.currentTimeMillis() - ageDays * 24 * 60 * 60 * 1000)
    }

    @Test
    fun keepsRecentImagesAndRemovesTheRest() {
        val dir = WineImageCache.prepare(tmp.root)
        file(dir, "1-2-3", 1)
        file(dir, "1-2-3.pid", 0)
        file(dir, "1-3-4.55.tmp", 0)
        file(dir, "1-5-6", 40)
        assertEquals(dir, WineImageCache.prepare(tmp.root))
        assertEquals(listOf("1-2-3"), dir.list()!!.toList())
    }

    @Test
    fun theOldestImagesGoWhenThereAreTooMany() {
        val dir = WineImageCache.prepare(tmp.root)
        // Sparse files: they take no space here.
        file(dir, "new", 1, WineImageCache.MAX_BYTES - 10)
        file(dir, "old", 2, 100)
        WineImageCache.prepare(tmp.root)
        assertEquals(listOf("new"), dir.list()!!.toList())
    }
}
