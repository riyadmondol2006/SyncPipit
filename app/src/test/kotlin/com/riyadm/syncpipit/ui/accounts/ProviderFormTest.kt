package com.riyadm.syncpipit.ui.accounts

import com.riyadm.syncpipit.core.model.Account
import com.riyadm.syncpipit.core.model.AuthKind
import com.riyadm.syncpipit.core.model.FieldKind
import com.riyadm.syncpipit.core.model.ProviderField
import com.riyadm.syncpipit.core.model.ProviderGroup
import com.riyadm.syncpipit.core.model.ProviderSpec
import com.riyadm.syncpipit.engine.ProviderCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderFormTest {
    private val spec = ProviderSpec(
        "sftp", "SFTP", ProviderGroup.NETWORK, AuthKind.FORM, "sftp",
        listOf(
            ProviderField("host", FieldKind.HOST, "field_server", required = true),
            ProviderField("port", FieldKind.PORT, "field_port", default = "22"),
            ProviderField("auth", FieldKind.CHOICE, "field_auth", default = "password", choices = listOf("password" to "a", "key" to "b")),
            ProviderField("pass", FieldKind.PASSWORD, "field_password", required = true, visibleWhen = "auth" to setOf("password")),
            ProviderField("key", FieldKind.FILE, "field_key", required = true, visibleWhen = "auth" to setOf("key")),
            ProviderField("protected", FieldKind.TOGGLE, "x", default = "false", visibleWhen = "auth" to setOf("key")),
            ProviderField("phrase", FieldKind.PASSWORD, "y", visibleWhen = "protected" to setOf("true")),
        ),
        isLan = true,
    )
    private val filled = ProviderForm.defaults(spec) + mapOf("host" to " nas.local ", "pass" to " secret ")

    private fun keys(values: Map<String, String>) = ProviderForm.visible(spec, values).map { it.key }

    @Test fun `fields follow the choice they depend on`() {
        assertEquals(listOf("host", "port", "auth", "pass"), keys(filled))
        assertEquals(listOf("host", "port", "auth", "key", "protected"), keys(filled + ("auth" to "key")))
        assertEquals(listOf("host", "port", "auth", "key", "protected", "phrase"), keys(filled + mapOf("auth" to "key", "protected" to "true")))
    }

    @Test fun `a field that depends on a hidden field stays hidden`() = assertFalse("phrase" in keys(filled + ("protected" to "true")))

    @Test fun `only visible fields can block and only they are sent`() {
        assertTrue(ProviderForm.problems(spec, filled).isEmpty())
        val values = filled + mapOf("auth" to "key")
        assertEquals(mapOf("key" to FieldProblem.REQUIRED), ProviderForm.problems(spec, values))
        assertFalse("pass" in ProviderForm.result(spec, values))
    }

    @Test fun `text is trimmed, passwords are not`() {
        val result = ProviderForm.result(spec, filled)
        assertEquals("nas.local", result["host"])
        assertEquals(" secret ", result["pass"])
    }

    @Test fun `ports and hosts are checked`() {
        val port = spec.fields[1]
        listOf("0", "65536", "-1", "22a", "99999999999").forEach { assertEquals(it, FieldProblem.BAD_PORT, ProviderForm.problem(port, it)) }
        listOf("1", "65535", " 22 ", "").forEach { assertNull(it, ProviderForm.problem(port, it)) }
        val host = spec.fields[0]
        listOf("smb://nas", "nas/share", "\\\\nas", "my nas").forEach { assertEquals(it, FieldProblem.BAD_HOST, ProviderForm.problem(host, it)) }
        listOf("nas", "192.168.1.5", "fe80::1", "nas.example.org").forEach { assertNull(it, ProviderForm.problem(host, it)) }
    }

    @Test fun `addresses get a scheme and are checked`() {
        val url = ProviderField("url", FieldKind.URL, "u", required = true)
        val dav = spec.copy(fields = listOf(url))
        assertEquals("https://cloud.example.org/dav", ProviderForm.result(dav, mapOf("url" to " cloud.example.org/dav ")).getValue("url"))
        assertEquals("http://nas:8080", ProviderForm.result(dav, mapOf("url" to "http://nas:8080")).getValue("url"))
        listOf("https://", "ftp://x.org", "not a url").forEach { assertEquals(it, FieldProblem.BAD_URL, ProviderForm.problem(url, it)) }
        assertTrue(ProviderForm.isUnencrypted("HTTP://nas"))
        assertFalse(ProviderForm.isUnencrypted("nas"))
    }

    @Test fun `plain http needs the switch where there is one`() {
        val dav = spec.copy(fields = listOf(ProviderField("url", FieldKind.URL, "u", required = true), ProviderField(ProviderForm.INSECURE, FieldKind.TOGGLE, "i", default = "false")))
        assertEquals(mapOf("url" to FieldProblem.UNENCRYPTED), ProviderForm.problems(dav, mapOf("url" to "http://nas", ProviderForm.INSECURE to "false")))
        assertTrue(ProviderForm.problems(dav, mapOf("url" to "http://nas", ProviderForm.INSECURE to "true")).isEmpty())
        assertTrue(ProviderForm.problems(dav, mapOf("url" to "nas")).isEmpty())
    }

    @Test fun `reconnecting keeps the stored password and fills in what is known`() {
        val account = Account("a", "sftp", "NAS", "media", "nas.local")
        val values = ProviderForm.defaults(spec) + ProviderForm.prefill(spec, account)
        assertEquals("nas.local", values["host"])
        assertEquals(mapOf("pass" to FieldProblem.REQUIRED), ProviderForm.problems(spec, values))
        assertTrue(ProviderForm.problems(spec, values, reconnecting = true).isEmpty())
        assertTrue(ProviderForm.prefill(spec, account.copy(server = "smb://not a host")).isEmpty())
    }

    @Test fun `every real provider starts with a form that can be shown and filled in`() {
        for (provider in ProviderCatalog.all) {
            val values = ProviderForm.defaults(provider)
            val shown = ProviderForm.visible(provider, values)
            // Whatever blocks at the start is an empty required field, never a default the app itself put there.
            ProviderForm.problems(provider, values).forEach { (key, problem) -> assertEquals("${provider.id}/$key", FieldProblem.REQUIRED, problem) }
            // An advanced field is folded away, so it must not be the one that blocks.
            assertTrue(provider.id, shown.none { it.advanced && it.required && values[it.key].isNullOrEmpty() })
        }
    }

    @Test fun `reconnecting to the same place keeps the sync state, anything else does not`() {
        val before = Account("a", "smb", "NAS", "media", "nas.local")
        val smb = ProviderCatalog.find("smb")!!
        val values = ProviderForm.defaults(smb) + mapOf("host" to "nas.local", "user" to "media", "ui.path" to "photos")
        fun elsewhere(after: Account = before, new: Map<String, String> = values, stored: Map<String, String> = values) = ProviderForm.leadsElsewhere(smb, before, after, stored, new)
        assertFalse(elsewhere())
        assertFalse(elsewhere(new = values + mapOf("pass" to "new", "port" to "4450", "ui.encrypt" to "true")))
        assertTrue(elsewhere(new = values + ("ui.path" to "")))
        assertTrue(elsewhere(after = before.copy(server = "other.local")))
        assertTrue(elsewhere(after = before.copy(userLabel = "guest")))
        assertTrue("unknown counts as moved", elsewhere(stored = emptyMap()))
        val drive = ProviderCatalog.find("dropbox")!!
        val mine = Account("b", "dropbox", "Dropbox", "me@example.com")
        assertFalse(ProviderForm.leadsElsewhere(drive, mine, mine, emptyMap(), emptyMap()))
        assertTrue(ProviderForm.leadsElsewhere(drive, mine, mine.copy(userLabel = "other@example.com"), emptyMap(), emptyMap()))
    }

    @Test fun `accounts of one service get different names`() {
        val account = Account("a", "gdrive", "Google Drive", "me@example.com")
        assertEquals("Google Drive", accountName(account, listOf("NAS")))
        assertEquals("Google Drive (me@example.com)", accountName(account, listOf("Google Drive")))
        assertEquals("Google Drive (me@example.com) 2", accountName(account, listOf("Google Drive", "Google Drive (me@example.com)")))
        assertEquals("Google Drive 2", accountName(account.copy(userLabel = ""), listOf("Google Drive")))
    }

    @Test fun `initials are short and tell similar names apart`() {
        assertEquals(listOf("GD", "OD", "Ne", "pC", "ME", "KD"), listOf("Google Drive", "OneDrive", "Nextcloud", "pCloud", "MEGA", "K-Drive").map(::monogram))
        ProviderCatalog.all.forEach { assertTrue(it.displayName, monogram(it.displayName).length in 1..2) }
    }

    @Test fun `local servers are recognised`() {
        listOf("nas", "nas.local", "192.168.0.4", "10.1.2.3", "172.20.0.1", "100.100.1.1", "fe80::1", "[fd00::5]").forEach { assertTrue(it, ProviderForm.isLocalHost(it)) }
        listOf("example.org", "8.8.8.8", "172.32.0.1", "2001:db8::1", "localhost", "").forEach { assertFalse(it, ProviderForm.isLocalHost(it)) }
        assertTrue(ProviderForm.isLocal(spec, filled))
        assertFalse(ProviderForm.isLocal(spec, filled + ("host" to "files.example.org")))
        val dav = spec.copy(isLan = false, fields = listOf(ProviderField("url", FieldKind.URL, "u")))
        assertTrue(ProviderForm.isLocal(dav, mapOf("url" to "http://192.168.1.9:8080/dav")))
        assertTrue(ProviderForm.isLocal(dav, mapOf("url" to "nas.local:5006/dav")))
        assertFalse(ProviderForm.isLocal(dav, mapOf("url" to "https://cloud.example.org")))
    }

    @Test fun `hardware and broadcast addresses`() {
        assertEquals("00:1A:2B:3C:4D:5E", normalizeMac("00-1a-2B-3c-4d-5e"))
        assertEquals("00:1A:2B:3C:4D:5E", normalizeMac(" 001A2B3C4D5E "))
        listOf("", "00:1A:2B:3C:4D", "00:1A:2B:3C:4D:5G", "00:1A:2B:3C:4D:5E:6F").forEach { assertNull(it, normalizeMac(it)) }
        assertTrue(isIpv4("255.255.255.255"))
        listOf("", "1.2.3", "1.2.3.256", "a.b.c.d", "1.2.3.4.5").forEach { assertFalse(it, isIpv4(it)) }
    }
}
