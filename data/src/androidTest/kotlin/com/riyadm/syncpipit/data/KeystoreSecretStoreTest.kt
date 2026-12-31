package com.riyadm.syncpipit.data

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyStore

@RunWith(AndroidJUnit4::class)
class KeystoreSecretStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefs = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)
    private fun store() = KeystoreSecretStore(context, NAME, NAME)
    private fun loseKey() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(NAME)

    @After fun clean() {
        loseKey()
        prefs.edit().clear().commit()
    }

    @Test fun secretsSurviveARestartAndAreNotReadable() = runBlocking {
        store().put("oauth.x", "geheim ü")
        assertEquals("geheim ü", store().get("oauth.x"))
        assertFalse(prefs.all.values.joinToString().contains("geheim"))
        store().put("oauth.x", null)
        assertNull(store().get("oauth.x"))
    }

    @Test fun oneSecretCannotStandInForAnother() = runBlocking {
        store().put("a", "one")
        prefs.edit().putString("s.b", prefs.getString("s.a", null)).commit()
        assertNull(store().get("b"))
        assertEquals("one", store().get("a"))
    }

    @Test fun losingTheKeyLosesSecretsButNothingElse() = runBlocking {
        store().put("a", "one")
        store().setPin("4711")
        loseKey()
        assertTrue(store().has("a"))
        assertNull(store().get("a"))
        assertFalse("gone for good, so a new one may be made", store().has("a"))
        store().put("a", "two")
        assertEquals("two", store().get("a"))
        assertTrue("the app lock does not depend on the key", store().checkPin("4711"))
    }

    @Test fun damagedValuesReadAsMissing() = runBlocking {
        store().put("a", "one")
        prefs.edit().putString("s.a", "%%%").putString("s.b", "AAAA").commit()
        assertNull(store().get("a"))
        assertNull(store().get("b"))
    }

    @Test fun pin() = runBlocking {
        assertFalse(store().hasPin())
        assertFalse(store().checkPin(""))
        store().setPin("0042")
        assertTrue(store().hasPin())
        assertTrue(store().checkPin("0042"))
        assertFalse(store().checkPin("42"))
        assertFalse(prefs.all.values.joinToString().contains("0042"))
        store().setPin(null)
        assertFalse(store().hasPin())
    }

    private companion object {
        const val NAME = "secret-store-test"
    }
}
