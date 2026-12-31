package com.riyadm.syncpipit.shortcut

import com.riyadm.syncpipit.core.util.RelPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareJobTest {
    @Test fun `names from other apps cannot leave the folder`() {
        assertEquals("passwd", safeFileName("../../etc/passwd"))
        assertEquals("file", safeFileName(".."))
        assertEquals("file", safeFileName(""))
        assertEquals("file", safeFileName("  "))
        assertEquals("file", safeFileName(".syncpipit-trash"))
        assertEquals("a_b_.txt", safeFileName("a\nb?.txt"))
        assertEquals("notes", safeFileName("notes. "))
    }

    @Test fun `ordinary names stay as they are`() =
        listOf("photo.jpg", ".hidden", "Übergröße 数.pdf", "a.tar.gz", "no extension").forEach { assertEquals(it, safeFileName(it)) }

    @Test fun `long names keep their extension and stay valid`() {
        for (name in listOf("x".repeat(400) + ".jpeg", "数".repeat(200) + ".pdf", "😀".repeat(100) + ".png")) {
            val short = safeFileName(name)
            assertTrue(short, RelPath.isValidOnDevice(short) && short.toByteArray().size <= 220)
            assertEquals(name.substringAfterLast('.'), short.substringAfterLast('.'))
        }
    }

    @Test fun `an existing file is never replaced`() {
        val taken = setOf("photo.jpg", "photo (2).jpg")
        assertEquals("photo (3).jpg", uniqueName("photo.jpg") { it in taken })
        assertEquals("other.jpg", uniqueName("other.jpg") { it in taken })
    }
}
