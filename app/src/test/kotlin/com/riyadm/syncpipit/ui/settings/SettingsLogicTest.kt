package com.riyadm.syncpipit.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsLogicTest {
    @Test fun `release notes lose their marks`() {
        val notes = plainNotes("<!-- hidden\nstill hidden -->\n## What's new\n\n- **Faster** scans ([#12](https://x.y/12))\n* `sftp` keys\n---\nPlain [link](https://x.y).")
        assertEquals(
            listOf(
                NoteLine(NoteKind.HEADING, "What's new"), NoteLine(NoteKind.BULLET, "Faster scans (#12)"),
                NoteLine(NoteKind.BULLET, "sftp keys"), NoteLine(NoteKind.TEXT, "Plain link."),
            ),
            notes,
        )
    }

    @Test fun `phone makers are recognised by brand first`() {
        assertEquals(PhoneMaker.SAMSUNG, PhoneMaker.of("samsung", "samsung"))
        assertEquals(PhoneMaker.XIAOMI, PhoneMaker.of("Xiaomi", "POCO"))
        assertEquals(PhoneMaker.OPPO, PhoneMaker.of("OPPO", "realme"))
        assertNull(PhoneMaker.of("Google", "google"))
    }

    @Test fun `names survive both shells`() {
        assertEquals("\"'Camera'\"", shellQuote("Camera"))
        assertEquals("\"'It'\\\\''s \\\$HOME'\"", shellQuote("It's \$HOME"))
    }

    @Test fun `secrets are long, random and safe in any app`() {
        val secrets = List(50) { generateSecret() }
        assertEquals(50, secrets.toSet().size)
        assertTrue(secrets.all { it.length == 24 && it.all(Char::isLetterOrDigit) })
    }
}
