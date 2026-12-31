package com.riyadm.syncpipit.data

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import com.riyadm.syncpipit.core.contract.SettingsRepository
import com.riyadm.syncpipit.core.model.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream

internal object SettingsSerializer : Serializer<AppSettings> {
    override val defaultValue = AppSettings()

    override suspend fun readFrom(input: InputStream): AppSettings = decode(input.readBytes().decodeToString())

    override suspend fun writeTo(t: AppSettings, output: OutputStream) = output.write(AppJson.encodeToString(t).toByteArray())

    /** One value that no longer parses costs only that value, not every setting. */
    fun decode(text: String): AppSettings = try {
        AppJson.decodeFromString(text)
    } catch (_: SerializationException) {
        val fields = try {
            AppJson.parseToJsonElement(text) as? JsonObject
        } catch (e: SerializationException) {
            throw CorruptionException("Settings are not valid JSON", e)
        } ?: throw CorruptionException("Settings are not a JSON object")
        val good = fields.filter { (key, value) ->
            runCatching { AppJson.decodeFromJsonElement(AppSettings.serializer(), JsonObject(mapOf(key to value))) }.isSuccess
        }
        if (good.isEmpty()) throw CorruptionException("No setting could be read")
        AppJson.decodeFromJsonElement(AppSettings.serializer(), JsonObject(good))
    }
}

class DataStoreSettings internal constructor(private val store: DataStore<AppSettings>) : SettingsRepository {
    constructor(context: Context) : this(open(File(context.filesDir, "settings.json")))

    override val settings: Flow<AppSettings> = store.data
    override suspend fun current() = store.data.first()
    override suspend fun update(change: (AppSettings) -> AppSettings) {
        store.updateData { change(it) }
    }

    companion object {
        internal fun open(file: File, scope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())): DataStore<AppSettings> =
            DataStoreFactory.create(
                serializer = SettingsSerializer,
                // Unreadable settings may have said "autosync off" or "Wi-Fi only", so nothing starts by itself until the user looks.
                corruptionHandler = ReplaceFileCorruptionHandler { AppSettings(onboardingDone = true, autosync = false) },
                scope = scope,
                produceFile = { file },
            )
    }
}
