package com.ondalive.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TvGuideStoreTest {
    @get:Rule val temp = TemporaryFolder()
    private val now = 1_798_000_000_000L
    private val listing = Programme("Notícias", now, now + 60_000, "Edição da noite")

    @Test
    fun `a new instance reads saved schedules and empty responses including refresh times`() {
        val store = TvGuideStore(temp.root)
        val current = StoredGuide(listOf(listing), now + 60_000)
        val empty = StoredGuide(emptyList(), now + 900_000)
        store.write("first", current)
        store.write("second", empty)
        val restarted = TvGuideStore(temp.root)
        assertEquals(current, restarted.read("first"))
        assertEquals(empty, restarted.read("second"))
        restarted.write("first", empty)
        assertEquals(empty, store.read("first"))
    }

    @Test
    fun `missing damaged and unavailable cache files are harmless`() {
        val store = TvGuideStore(temp.root)
        assertNull(store.read("missing"))
        val guide = StoredGuide(listOf(listing), now)
        store.write("station", guide)
        val file = temp.root.listFiles()!!.single()
        file.writeBytes(file.readBytes().dropLast(4).toByteArray())
        assertNull(store.read("station"))
        val unavailable = TvGuideStore(file)
        unavailable.write("station", guide)
        assertNull(unavailable.read("station"))
    }

    @Test
    fun `bounds the number of listings and periodically removes old channels`() {
        val store = TvGuideStore(temp.root)
        val empty = StoredGuide(emptyList(), now)
        store.write("old", empty)
        temp.root.listFiles()!!.single().setLastModified(1_000L)
        repeat(255) { store.write("station$it", empty) }
        store.write("latest", StoredGuide(List(49) { listing }, now))
        assertNull(store.read("old"))
        assertEquals(48, store.read("latest")?.programmes?.size)
        assertEquals(256, temp.root.listFiles()!!.size)
    }
}
