package com.riyadm.syncpipit.core.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NamePatternTest {
    private fun check(pattern: String, path: String, expected: Boolean) =
        assertEquals("$pattern on $path", expected, NamePattern.parse(pattern)!!.matches(path))

    @Test fun `extension matches at any depth and ignores case`() {
        check("*.jpg", "DOG.JPG", true)
        check("*.jpg", "a/b/dog.jpg", true)
        check("*.jpg", "dog.jpeg", false)
        check("*.jpg", "dog.jpg.txt", false)
    }

    @Test fun `leading slash anchors to the top folder`() {
        check("/.thumbs", ".thumbs", true)
        check("/.thumbs", "a/.thumbs", false)
        check(".thumbs", "a/.thumbs", true)
    }

    @Test fun `a matched folder covers everything below it`() {
        check("node_modules", "web/node_modules/x/y.js", true)
        check("/Music/", "Music/a/b.mp3", true)
        check("Music", "MusicVideos/a.mp4", false)
    }

    @Test fun `single star stops at slashes and double star does not`() {
        check("**/masters/**.png", "masters/x.png", true)
        check("**/masters/**.png", "a/masters/b/x.png", true)
        check("**/masters/*.png", "a/masters/x.png", true)
        check("**/masters/*.png", "a/masters/b/x.png", false)
    }

    @Test fun classes() {
        check("201[5678]*.png", "2016-a.png", true)
        check("201[5678]*.png", "2019-a.png", false)
        check("img[!0-9].png", "imgA.png", true)
        check("img[^0-9].png", "img7.png", false)
    }

    @Test fun alternatives() {
        check("Best{cat,dog}.jpg", "bestDog.JPG", true)
        check("Best{cat,dog}.jpg", "bestcow.jpg", false)
        check("*.{jp{g,eg},png}", "a.jpeg", true)
        check("x{,1}.txt", "x.txt", true)
    }

    @Test fun `number ranges use the whole number`() {
        check("Report {8..80}.pdf", "Report 8.pdf", true)
        check("Report {8..80}.pdf", "Report 80.pdf", true)
        check("Report {8..80}.pdf", "Report 81.pdf", false)
        check("Report {8..80}.pdf", "Report 008.pdf", true)
        check("{2015..2018}*.png", "2016_01_27_142312.png", true)
        check("{2015..2018}*.png", "20160127_142312.png", false)
        check("{1..9}", "99999999999999999999999999", false)
    }

    @Test fun `escapes and unclosed brackets are literal`() {
        check("a\\*b", "a*b", true)
        check("a\\*b", "axb", false)
        check("a[b", "a[b", true)
        check("a{b", "a{b", true)
        check("a\\", "a\\", true)
    }

    @Test fun `question mark is one character even for emoji`() {
        check("?.txt", "😀.txt", true)
        check("??.txt", "😀.txt", false)
    }

    @Test fun `blank lines are ignored`() = assertNull(NamePattern.parse("   "))

    @Test(timeout = 2_000) fun `hostile patterns stay fast`() =
        check("*a*a*a*a*a*a*a*a*a*a*a*a*b", "a".repeat(5_000), false)
}
