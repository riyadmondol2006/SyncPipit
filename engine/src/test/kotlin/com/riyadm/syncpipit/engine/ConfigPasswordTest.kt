package com.riyadm.syncpipit.engine

import com.riyadm.syncpipit.core.contract.SecretStore
import com.riyadm.syncpipit.core.model.SyncException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ConfigPasswordTest {
    private class Store(var stored: String?, var answers: Boolean) : SecretStore {
        override suspend fun get(key: String) = stored.takeIf { answers }
        override suspend fun has(key: String) = stored != null
        override suspend fun put(key: String, value: String?) { stored = value }
        override suspend fun setPin(pin: String?) = Unit
        override suspend fun checkPin(pin: String) = false
        override suspend fun hasPin() = false
    }

    @Test fun `a password is made once and kept while the Keystore is busy`() = runBlocking {
        val store = Store(null, answers = true)
        val password = NativeTransport.configPassword(store)
        assertEquals(64, password.length)
        store.answers = false
        assertThrows(SyncException::class.java) { runBlocking { NativeTransport.configPassword(store) } }
        store.answers = true
        assertEquals(password, NativeTransport.configPassword(store))
    }
}
