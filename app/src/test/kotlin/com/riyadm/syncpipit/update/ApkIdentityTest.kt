package com.riyadm.syncpipit.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ApkIdentityTest {
    private val installed = ApkIdentity("com.riyadm.syncpipit", 1_000_004, setOf("key"))

    @Test fun `newer build with the same key passes`() = assertNull(compareIdentity(installed, installed.copy(versionCode = 1_000_005)))

    @Test fun `anything else is refused`() {
        assertEquals(ApkProblem.UNREADABLE, compareIdentity(installed, null))
        assertEquals(ApkProblem.UNREADABLE, compareIdentity(installed, installed.copy(versionCode = 1_000_005, signers = emptySet())))
        assertEquals(ApkProblem.NOT_NEWER, compareIdentity(installed, installed))
        assertEquals(ApkProblem.NOT_NEWER, compareIdentity(installed, installed.copy(versionCode = 1)))
        assertEquals(ApkProblem.OTHER_APP, compareIdentity(installed, installed.copy(packageName = "x", versionCode = 2_000_000)))
        assertEquals(ApkProblem.OTHER_SIGNER, compareIdentity(installed, installed.copy(versionCode = 2_000_000, signers = setOf("other"))))
        assertEquals(ApkProblem.OTHER_SIGNER, compareIdentity(installed, installed.copy(versionCode = 2_000_000, signers = setOf("key", "other"))))
    }
}
