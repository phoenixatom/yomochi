package dev.yomochi.app

import java.time.Instant
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the Kobo says, in the shapes cmd/yomochi/server.go sends. */
class AnswersTest {
    @Test fun info() {
        val info = json.decodeFromString<KoboInfo>(
            """{"name":"Libra Colour 1A2B","model":"Libra Colour","serial":"1A2B","firmware":"4.45.23792","battery":{"level":60,"charging":true},
               "free":24300000000,"total":29800000000,"books":2,"locked":true,"displayName":"Sam’s Libra","version":"9","new":{"a":[1]}}""",
        )
        assertEquals(KoboInfo.Battery(60, true), info.battery)
        assertEquals(24_300_000_000, info.free)
        assertEquals(true, info.locked)
        // From older software.
        val old = json.decodeFromString<KoboInfo>("""{"name":"a","model":"b","serial":"","firmware":"","battery":null,"free":1,"total":2,"books":0}""")
        assertNull(old.battery)
        assertNull(old.locked)
        assertEquals(old, json.decodeFromString<KoboInfo>(json.encodeToString(old)))
    }

    @Test fun books() {
        val (dune, loose) = json.decodeFromString<BooksAnswer>(
            """{"books":[{"name":"Books/Frank Herbert - Dune.kepub.epub","size":1230000,"mtime":1790000000,"title":"Dune","author":"Frank Herbert",
                          "inLibrary":true,"progress":12,"id":"file:///mnt/onboard/Books/Frank Herbert - Dune.kepub.epub","cover":true},
                         {"name":"Books/notes.v2.pdf","size":900,"mtime":1790000000.5,"title":"","inLibrary":false}]}""",
        ).books
        assertEquals("Frank Herbert · KEPUB · 12% read", dune.details)
        assertEquals("notes.v2", loose.displayTitle)
        assertTrue(loose.details.startsWith("PDF · 900 "))
        assertEquals(false, loose.inLibrary)
        assertEquals(listOf(dune), listOf(dune, loose).matching(" herb"))
    }

    @Test fun reading() {
        val summary = json.decodeFromString<ReadingSummary>(
            """{"reading":[{"id":"1","title":"Dune","author":"Frank Herbert","series":"Dune","seriesNumber":"1","status":1,"progress":40,"secondsRead":3700,
                            "secondsLeft":60,"lastRead":"2026-10-08T19:51:21Z","cover":true}],
                "finished":[{"id":"2","title":"Emma","status":2,"progress":100,"finished":"2026-09-20T20:10:00.000","cover":false}],"byTime":[],
                "stats":{"books":3,"reading":1,"finished":1,"notStarted":1,"secondsRead":3700}}""",
        )
        assertEquals("Dune #1", summary.reading[0].seriesLabel)
        assertEquals(Instant.parse("2026-10-08T19:51:21Z"), summary.reading[0].lastReadDate)
        assertEquals(Instant.parse("2026-09-20T20:10:00Z"), summary.finished[0].finishedDate)
        assertNull(summary.hidden)
        val hidden = summary.hiding(summary.reading[0])
        assertTrue(hidden.reading.isEmpty())
        assertEquals("Dune", hidden.hidden?.single()?.title)
    }

    @Test fun highlights() {
        val detail = json.decodeFromString<BookDetail>(
            """{"book":{"id":"1","title":"Emma","author":"Jane Austen","status":1,"progress":3,"cover":true},
                "highlights":[{"type":"highlight","text":"Badly done","position":57.8,"created":"2026-10-04"},{"type":"note","note":"Why?"}]}""",
        )
        assertEquals("Emma\nJane Austen\n\n[58%]\n“Badly done”\n\nNote: Why?\n", detail.export())
    }

    @Test fun settings() {
        val settings = json.decodeFromString<SettingsAnswer>(
            """{"settings":{"name":"","hidden":["1"],"kepub":true,"metadata":false,"cleanNames":true,
                "providers":[{"id":"apple","enabled":true},{"id":"hardcover","enabled":false}],"googleApiKeySet":true,"hardcoverTokenSet":false},"pin":true}""",
        ).settings
        assertTrue(settings.googleApiKeySet)
        // The hidden list and the keys must never be sent along.
        assertEquals(
            """{"name":"Sam’s","kepub":true,"metadata":false,"cleanNames":true,"providers":[{"id":"apple","enabled":true},{"id":"hardcover","enabled":false}]}""",
            settings.copy(name = "Sam’s").edited().toString(),
        )
    }

    @Test fun uploads() {
        val result = json.decodeFromString<UploadResult>("""{"name":"Dune.kepub.epub","converted":true,"metadata":"apple"}""")
        assertEquals("Converted to KEPUB · Details from Apple Books", result.note)
        assertNull(json.decodeFromString<UploadResult>("""{"name":"Dune.pdf","skipped":true}""").note)
    }

    @Test fun remote() {
        val on = json.decodeFromString<Remote>("""{"on":true,"code":"0123-4567-89AB-CDEF-GHJF"}""")
        assertEquals("0123456789ABCDEFGHJF", on.link?.value)
        assertNull(on.copy(on = false).link)
        assertNull(json.decodeFromString<Remote>("""{"on":false}""").link)
    }

    @Test fun errors() {
        Http.check(204, ByteArray(0))
        val locked = assertThrows(KoboError::class.java) { Http.check(401, """{"error":"wrong PIN"}""".toByteArray()) }
        assertTrue(locked.needsPIN)
        assertEquals("wrong PIN", locked.message)
        val broken = assertThrows(KoboError::class.java) { Http.check(500, "<html>".toByteArray()) }
        assertEquals("The Kobo returned an error (500).", broken.message)
    }

    @Test fun names() {
        assertEquals("Dune", BookName.title("Books/Dune.KEPUB.epub"))
        assertEquals("KEPUB", BookName.format("Books/Dune.kepub.epub"))
        assertEquals(".hidden", BookName.title(".hidden"))
        assertEquals("", BookName.format("My.Books/README"))
        val url = KoboClient("a", "http://192.168.1.9:80").bookURL("Books/A & B? #1 – é.epub")
        assertEquals("/api/books/Books%2FA%20&%20B%3F%20%231%20%E2%80%93%20%C3%A9.epub", url.encodedPath)
    }

    @Test fun figures() {
        assertEquals("24.3 GB", fileSize(24_300_000_000, Locale.US))
        assertEquals("731 KB", fileSize(731_000, Locale.US))
        assertEquals("1.2 MB", fileSize(1_200_000, Locale.US))
        assertEquals("1 MB", fileSize(999_900, Locale.US))
        assertEquals("38 h", shortTime(137_200))
        assertEquals("45 min", shortTime(2_730))
        assertNull(koboDate(""))
        assertNull(koboDate("yesterday"))
        assertEquals(Instant.parse("2026-10-08T17:51:21Z"), koboDate("2026-10-08T19:51:21+02:00"))
    }

    @Test fun plainHTTPStaysNearby() {
        for (near in listOf("192.168.1.9", "10.0.0.2", "172.20.10.3", "169.254.3.4", "127.0.0.1", SampleKobo.HOST)) assertTrue(near, LocalOnly.allows(near))
        for (far in listOf("8.8.8.8", "172.32.0.1", "example.com", "192.168.1", "yomochi-relay.seastack.mv")) assertFalse(far, LocalOnly.allows(far))
    }
}
