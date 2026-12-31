package com.riyadm.syncpipit.engine

import com.riyadm.syncpipit.core.model.FieldKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ProviderCatalogTest {
    /** backend -> option -> whether rclone expects it obscured. Written by options_test.go from the linked backends. */
    private val options = javaClass.getResource("/backend-options.json")!!.readText().let { text ->
        Json.parseToJsonElement(text).jsonObject.mapValues { (_, list) ->
            list.jsonArray.associate { it.jsonObject.getValue("name").jsonPrimitive.content to (it.jsonObject["password"]?.jsonPrimitive?.boolean ?: false) }
        }
    }
    private val strings = Regex("""<string name="([^"]+)"[^>]*>([^<]+)</string>""")
        .findAll(File("src/main/res/values/strings_providers.xml").readText()).associate { it.groupValues[1] to it.groupValues[2] }

    @Test
    fun idsAndKeysAreUnique() {
        assertEquals(ProviderCatalog.all.size, ProviderCatalog.all.map { it.id }.toSet().size)
        for (spec in ProviderCatalog.all) assertEquals(spec.id, spec.fields.size, spec.fields.map { it.key }.toSet().size)
    }

    @Test
    fun everyFieldIsAnOptionOfItsBackend() {
        for (spec in ProviderCatalog.all) {
            val known = options[spec.backend] ?: error("backend ${spec.backend} is not linked in")
            for (field in spec.fields.filterNot { it.key.startsWith("ui.") }) {
                assertTrue("${spec.id}: ${field.key}", field.key in known)
                if (known.getValue(field.key)) assertEquals("${spec.id}: ${field.key} is a secret", FieldKind.PASSWORD, field.kind)
            }
        }
    }

    @Test
    fun choicesAndConditionsAreConsistent() {
        for (spec in ProviderCatalog.all) for (field in spec.fields) {
            val name = "${spec.id}: ${field.key}"
            if (field.kind == FieldKind.CHOICE) assertTrue(name, field.default in field.choices.map { it.first }) else assertTrue(name, field.choices.isEmpty())
            if (field.kind == FieldKind.TOGGLE) assertEquals(name, "false", field.default)
            field.visibleWhen?.let { (key, values) ->
                val other = spec.fields.single { it.key == key }
                assertTrue(name, spec.fields.indexOf(other) < spec.fields.indexOf(field))
                assertTrue(name, other.choices.map { it.first }.containsAll(values))
            }
        }
    }

    @Test
    fun everyStringExistsAndIsUsed() {
        val used = ProviderCatalog.all.flatMap { it.fields }
            .flatMap { field -> listOfNotNull(field.labelRes, field.helpRes) + field.choices.map { it.second } }.toSet()
        assertEquals(used.sorted(), strings.keys.sorted())
        assertTrue(used.all { it.startsWith("field_") || it.startsWith("help_") || it.startsWith("choice_") })
    }

    @Test
    fun plainConnectionsAreNeverTheDefault() {
        for (id in listOf("webdav", "nextcloud", "owncloud", "s3")) {
            assertEquals("false", ProviderCatalog.find(id)!!.fields.single { it.key == UiKey.INSECURE }.default)
        }
        assertTrue(ProviderCatalog.find("ftp")!!.fields.single { it.key == UiKey.FTP_TLS }.default != "none")
    }
}
