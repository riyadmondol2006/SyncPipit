package com.riyadm.syncpipit.engine

import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.FieldKind
import com.riyadm.syncpipit.core.model.SyncException
import com.riyadm.syncpipit.engine.ServerUrl.hostAndPort
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ConnectFormTest {
    private val key = "-----BEGIN OPENSSH PRIVATE KEY-----\r\nabc\r\ndef\r\n-----END OPENSSH PRIVATE KEY-----\r\n"
    private val keyLine = "-----BEGIN OPENSSH PRIVATE KEY-----\\nabc\\ndef\\n-----END OPENSSH PRIVATE KEY-----\\n"

    private fun parse(id: String, vararg values: Pair<String, String>, previous: Map<String, String>? = null) =
        ConnectForm.parse(ProviderCatalog.find(id)!!, mapOf(*values), previous) { if (it == "content://key") key else error(it) }

    private fun failure(id: String, vararg values: Pair<String, String>): ErrorKind = try {
        parse(id, *values)
        throw AssertionError("accepted")
    } catch (e: SyncException) {
        e.error.kind
    }

    @Test
    fun smb() {
        val form = parse("smb", "host" to "\\\\NAS\\media\\", UiKey.PATH to "/photos/", "user" to " me ", "pass" to " pw ", UiKey.SMB_ENCRYPT to "true")
        assertEquals("NAS", form.options["host"])
        assertEquals("445", form.options["port"])
        assertEquals("me", form.options["user"])
        assertEquals("spaces belong to a password", " pw ", form.options["pass"])
        assertEquals("media/photos", form.root)
        assertEquals("true", form.options[SettingKey.SMB_ENCRYPT])
        assertEquals(setOf("pass"), form.obscured)

        val guest = parse("smb", "host" to "smb://192.168.1.2", UiKey.SMB_USER_TYPE to "guest", "user" to "left over", "pass" to "left over")
        assertEquals("guest", guest.options["user"])
        assertFalse("pass" in guest.options)
        assertEquals("", guest.root)
    }

    @Test
    fun sftp() {
        val form = parse("sftp", "host" to "sftp://fe80::1", "user" to "me", UiKey.SSH_AUTH to "key_text", UiKey.SSH_KEY_TEXT to key, "key_file_pass" to "pp", "pass" to "hidden", UiKey.PATH to "/srv/data/")
        assertEquals("[fe80::1]:22", form.ssh)
        assertEquals(keyLine, form.options["key_pem"])
        assertEquals(setOf("key_file_pass"), form.obscured)
        assertFalse("pass" in form.options)
        assertEquals("/srv/data", form.root)
        assertEquals(keyLine, parse("sftp", "host" to "h", "user" to "me", UiKey.SSH_AUTH to "key_file", UiKey.SSH_KEY_FILE to "content://key").options["key_pem"])
        assertEquals("2222", parse("sftp", "host" to "h", "user" to "me", "pass" to "x", "port" to "2222").options["port"])
        assertEquals(ErrorKind.UNKNOWN, failure("sftp", "host" to "h", "user" to "me"))
        assertEquals(ErrorKind.HOST_NOT_FOUND, failure("sftp", "host" to "h", "user" to "me", "pass" to "x", "port" to "99999"))
    }

    @Test
    fun ftp() {
        val explicit = parse("ftp", "host" to "h")
        assertEquals("true", explicit.options["explicit_tls"])
        assertTrue(explicit.ftps!!.explicit)
        assertEquals("anonymous", explicit.options["user"])
        assertEquals(setOf("pass"), explicit.obscured)
        val implicit = parse("ftp", "host" to "h", UiKey.FTP_TLS to "implicit", UiKey.FTP_ROOT to "root", "user" to "u")
        assertEquals("h:990", implicit.ftps!!.address)
        assertEquals("/", implicit.root)
        val plain = parse("ftp", "host" to "h", UiKey.FTP_TLS to "none", UiKey.FTP_ROOT to "other", UiKey.PATH to "pub/")
        assertNull(plain.ftps)
        assertEquals("21", plain.options["port"])
        assertEquals("pub", plain.root)
    }

    @Test
    fun plainHttpNeedsTheToggle() {
        assertEquals(ErrorKind.CERTIFICATE, failure("webdav", "url" to "http://nas/dav"))
        assertEquals(ErrorKind.CERTIFICATE, failure("s3", "provider" to "Minio", "endpoint" to "http://nas:9000", "access_key_id" to "a", "secret_access_key" to "b"))
        assertEquals("http://nas/dav", parse("webdav", "url" to "http://nas/dav", UiKey.INSECURE to "true").options["url"])
        assertEquals("https://nas/dav", parse("webdav", "url" to "nas/dav").options["url"])
    }

    @Test
    fun s3() {
        val form = parse("s3", "provider" to "AWS", "endpoint" to "http://left.over", "access_key_id" to "AK", "secret_access_key" to "sk", UiKey.BUCKET to "/bucket/")
        assertFalse("endpoint" in form.options)
        assertEquals("bucket", form.root)
        assertEquals("true", form.options["override.use_server_modtime"])
        assertTrue(form.obscured.isEmpty())
        assertEquals("s3.example.com:443", parse("s3", "provider" to "Other", "endpoint" to "s3.example.com/", "access_key_id" to "a", "secret_access_key" to "b").url!!.hostAndPort())
    }

    @Test
    fun emptySecretsKeepTheStoredOnesWhenReconnecting() {
        val form = parse("smb", "host" to "nas", "user" to "me", previous = mapOf("pass" to "obscured"))
        assertEquals(setOf("pass"), form.keep)
        assertFalse("pass" in form.options)
        assertEquals(setOf("key_pem"), parse("sftp", "host" to "h", "user" to "me", UiKey.SSH_AUTH to "key_text", previous = mapOf("key_pem" to keyLine)).keep)
    }

    /** Obscuring a value that rclone reads as it is, or the other way round, would break every sign-in. */
    @Test
    fun obscuresExactlyWhatRcloneExpects() {
        val options = Json.parseToJsonElement(javaClass.getResource("/backend-options.json")!!.readText()).jsonObject
        for (spec in ProviderCatalog.all) for (field in spec.fields.filter { it.kind == FieldKind.PASSWORD && !it.key.startsWith("ui.") }) {
            val expected = options.getValue(spec.backend).jsonArray.map { it.jsonObject }.single { it.text("name") == field.key }.text("password") == "true"
            assertEquals("${spec.id} ${field.key}", expected, field.key !in ConnectForm.PLAIN_SECRETS)
        }
    }

    @Test
    fun cloudAddresses() {
        for ((typed, base) in mapOf(
            "cloud.example.org" to "https://cloud.example.org/",
            "https://cloud.example.org/index.php/apps/files/?dir=/" to "https://cloud.example.org/",
            "https://example.org:8443/nextcloud/remote.php/dav/files/me" to "https://example.org:8443/nextcloud",
            "example.org/nextcloud/" to "https://example.org/nextcloud",
            "https://me:pw@example.org/login" to "https://example.org/",
        )) assertEquals(base, ServerUrl.cloudBase(ServerUrl.parse(typed, false)).toString())
        val files = ServerUrl.davFiles(ServerUrl.parse("example.org/nc", false), "Jörg Example@x")
        assertEquals("https://example.org/nc/remote.php/dav/files/J%C3%B6rg%20Example@x", files.toString())
        try {
            ServerUrl.parse("not a host", false)
            fail()
        } catch (e: SyncException) {
            assertEquals(ErrorKind.HOST_NOT_FOUND, e.error.kind)
        }
    }

    /** A blank start folder on reconnect would silently point the account's folder pairs somewhere else. */
    @Test
    fun `describing a stored account leads back to the same connection`() {
        val forms = listOf(
            "smb" to mapOf("host" to "nas.local", UiKey.PATH to "media/photos", "user" to "me", "pass" to "x", "domain" to "HOME", UiKey.SMB_ENCRYPT to "true"),
            "smb" to mapOf("host" to "fd00::1", UiKey.SMB_USER_TYPE to "guest"),
            "sftp" to mapOf("host" to "10.0.0.2", "port" to "2222", "user" to "me", "pass" to "x", UiKey.PATH to "/srv/data"),
            "sftp" to mapOf("host" to "h", "user" to "me", UiKey.SSH_AUTH to "key_text", UiKey.SSH_KEY_TEXT to key),
            "ftp" to mapOf("host" to "h", UiKey.FTP_TLS to "implicit", UiKey.FTP_ROOT to "root"),
            "ftp" to mapOf("host" to "h", "user" to "me", "pass" to "x", UiKey.FTP_TLS to "explicit", UiKey.FTP_ROOT to "other", UiKey.PATH to "/a/b"),
            "ftp" to mapOf("host" to "h", "user" to "me", "pass" to "x", UiKey.FTP_TLS to "none", UiKey.FTP_ROOT to "home"),
            "webdav" to mapOf("url" to "http://h:8080/dav/", UiKey.INSECURE to "true", "user" to "me", "pass" to "x"),
            "s3" to mapOf("provider" to "Minio", "endpoint" to "http://h:9000", UiKey.INSECURE to "true", "access_key_id" to "id", "secret_access_key" to "x", UiKey.BUCKET to "b/c"),
            "b2" to mapOf("account" to "id", "key" to "x", UiKey.BUCKET to "b"),
        )
        for ((id, values) in forms) {
            val spec = ProviderCatalog.find(id)!!
            val stored = parse(id, *values.toList().toTypedArray()).options
            val described = ConnectForm.describe(spec, stored)
            for (secret in listOf("pass", "secret_access_key", "key", UiKey.SSH_KEY_TEXT)) assertFalse("$id leaks $secret", secret in described)
            val again = parse(id, *described.toList().toTypedArray(), previous = stored)
            assertEquals(id, stored, again.options + again.keep.associateWith { stored.getValue(it) })
        }
    }

    @Test
    fun `describing a cloud account shows the address people know, not the file address`() {
        val spec = ProviderCatalog.find("nextcloud")!!
        val values = ConnectForm.describe(spec, mapOf("url" to "https://cloud.example.org/nc/remote.php/dav/files/me", "user" to "me", "pass" to "x"))
        assertEquals("https://cloud.example.org/nc", values["url"])
        assertEquals("me", values["user"])
        assertFalse("pass" in values)
        assertFalse("a used one-time code", UiKey.ONE_TIME_CODE in ConnectForm.describe(ProviderCatalog.find("mega")!!, mapOf("user" to "me", "2fa" to "123456")))
    }
}
