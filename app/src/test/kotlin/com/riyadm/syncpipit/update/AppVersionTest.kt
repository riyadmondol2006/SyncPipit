package com.riyadm.syncpipit.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppVersionTest {
    private fun v(text: String) = AppVersion.parse(text)!!

    @Test fun `numbers compare as numbers, not text`() {
        assertTrue(v("1.0.10") > v("1.0.9"))
        assertTrue(v("1.0.100") > v("1.0.99"))
        assertTrue(v("2.0") > v("1.99.99"))
    }

    @Test fun `missing parts count as zero`() = assertEquals(0, v("1.0").compareTo(v("1.0.0")))

    @Test fun `tag prefix is accepted`() = assertEquals(v("1.0.5"), v("v1.0.5"))

    @Test fun `development build is older than the release it leads to`() {
        assertTrue(v("1.0.0-dev") < v("1.0.0"))
        assertTrue(v("1.0.0-dev") < v("1.0.1"))
    }

    @Test fun `text that is not a version is rejected`() {
        listOf("", "latest", "1.x", "1..2", "99999999999.1", "1.0.1/../x").forEach { assertNull(it, AppVersion.parse(it)) }
    }
}
