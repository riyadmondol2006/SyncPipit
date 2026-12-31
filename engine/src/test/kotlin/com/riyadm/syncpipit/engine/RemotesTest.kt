package com.riyadm.syncpipit.engine

import com.riyadm.syncpipit.core.model.SyncException
import com.riyadm.syncpipit.core.plan.Entry
import com.riyadm.syncpipit.core.util.ReservedNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.StringReader

class RemotesTest {
    @Test
    fun connectionStringsQuoteTheirValues() {
        assertEquals("acc_a1:", Remotes.fs(Remotes.account("a1")))
        assertEquals("acc_a1:Photos, \"2026\": best", Remotes.fs("acc_a1", "Photos, \"2026\": best"))
        assertEquals("acc_a1,use_trash=\"false\":x", Remotes.fs("acc_a1", "x", mapOf("use_trash" to "false")))
        val inner = Remotes.fs("acc_a1", "a\"b", mapOf("use_trash" to "false"))
        assertEquals("pair_p1,remote=\"acc_a1,use_trash=\"\"false\"\":a\"\"b\":", Remotes.fs("pair_p1", options = mapOf("remote" to inner)))
    }

    @Test
    fun foreignIdsAreRefused() {
        for (id in listOf("", "a,b=c", "a:b", "../x", "a b")) assertThrows(SyncException::class.java) { Remotes.account(id) }
    }

    @Test
    fun joinsRoots() {
        assertEquals("", Remotes.join("", ""))
        assertEquals("a/b", Remotes.join("", "a/b"))
        assertEquals("/a", Remotes.join("/", "a"))
        assertEquals("/srv/data/a", Remotes.join("/srv/data", "a"))
        assertEquals("/", Remotes.join("/", ""))
    }

    @Test
    fun permanentDeleteOnlyWhereTheServiceHasIt() {
        for (spec in ProviderCatalog.all) {
            assertEquals(spec.id, spec.supportsPermanentDelete, Remotes.permanentDelete(spec.backend, "business").isNotEmpty())
        }
        assertTrue(Remotes.permanentDelete("onedrive", "personal").isEmpty())
    }

    @Test
    fun parsesListings() {
        val text = """
            {"p":"Album","s":0,"t":0,"d":true}
            {"p":"Album/a \"b\" \n 🐦.jpg","s":12,"t":1767139200123,"h":{"md5":"ab"}}
            {"p":"Album/doc","s":-1,"t":0,"later":"ignored"}
        """.trimIndent()
        assertEquals(
            listOf(
                Entry("Album", true),
                Entry("Album/a \"b\" \n 🐦.jpg", false, 12, 1767139200123, mapOf("md5" to "ab")),
                Entry("Album/doc", false, -1, 0),
            ),
            Listing.parse(StringReader(text).buffered()),
        )
    }

    @Test
    fun aCutOffListingIsAnError() {
        assertThrows(IllegalArgumentException::class.java) { Listing.parse(StringReader("{\"p\":\"a\",\"s\":1,\"t\":0}\n{\"p\":\"b").buffered()) }
    }

    @Test
    fun parsesAHundredThousandLines() {
        val lines = (1..100_000).joinToString("\n") { "{\"p\":\"DCIM/Camera/IMG_$it.jpg\",\"s\":$it,\"t\":1767139200000}" }
        val entries = Listing.parse(StringReader(lines).buffered())
        assertEquals(100_000, entries.size)
        assertEquals("DCIM/Camera/IMG_100000.jpg", entries.last().path)
    }

    @Test
    fun partFilesAreHiddenReservedAndShortEnough() {
        assertEquals("/a/.b.jpg.syncpipit-part", RcloneStorage.partFile(File("/a/b.jpg")).path)
        val long = "🐦".repeat(63)
        val parts = listOf("$long.a", "$long.b").map { RcloneStorage.partFile(File("/a", it)).name }
        assertNotEquals(parts[0], parts[1])
        for (part in parts) {
            assertTrue(part.toByteArray().size <= 255)
            assertTrue(ReservedNames.isReserved(part))
            assertEquals(part, String(part.toByteArray()))
        }
    }

    @Test
    fun officeFilesAreRewrittenBySharePoint() {
        assertTrue(RcloneStorage.rewrittenBySharePoint("a/b/Report.DOCX"))
        assertTrue(!RcloneStorage.rewrittenBySharePoint("a/docx"))
    }
}
