package com.riyadm.syncpipit.data

import androidx.datastore.core.CorruptionException
import com.riyadm.syncpipit.core.model.AppSettings
import com.riyadm.syncpipit.core.model.RetryMode
import com.riyadm.syncpipit.core.model.Schedule
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SettingsSerializerTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun `round trip keeps every value`() = runBlocking {
        val settings = AppSettings(schedule = Schedule.Weekly(setOf(1, 7), listOf(90)), retry = RetryMode.NEVER, historyDays = 5)
        val out = java.io.ByteArrayOutputStream().also { SettingsSerializer.writeTo(settings, it) }
        assertEquals(settings, SettingsSerializer.readFrom(out.toByteArray().inputStream()))
    }

    @Test fun `missing and unknown keys are fine`() {
        assertEquals(AppSettings(historyDays = 7), SettingsSerializer.decode("""{"historyDays":7,"fromTheFuture":{"a":[1]}}"""))
    }

    @Test fun `an unknown enum value falls back to its default`() {
        assertEquals(AppSettings(historyDays = 7), SettingsSerializer.decode("""{"retry":"SOMETIMES","historyDays":7}"""))
    }

    @Test fun `one damaged value does not reset the others`() {
        assertEquals(AppSettings(autosync = false, historyDays = 7), SettingsSerializer.decode("""{"autosync":false,"safety":"what","historyDays":7}"""))
    }

    @Test fun `garbage is reported as corruption`() {
        for (text in listOf("", "{", "[]", "null", "\u0000\u0000")) assertThrows(text, CorruptionException::class.java) { SettingsSerializer.decode(text) }
    }

    @Test fun `a corrupt file never starts sync by itself`() = runTest(UnconfinedTestDispatcher()) {
        val file = temp.newFile("settings.json").apply { writeText("\u0000\u0000\u0000") }
        val store = DataStoreSettings(DataStoreSettings.open(file, TestScope(UnconfinedTestDispatcher(testScheduler))))
        assertFalse(store.current().autosync)
        store.update { it.copy(historyDays = 9) }
        assertEquals(9, store.settings.first().historyDays)
        assertTrue(file.readText().startsWith("{"))
    }
}
