package app.versecards.data

import app.versecards.model.Card
import app.versecards.model.CardStyle
import app.versecards.model.LyricsOrigin
import app.versecards.model.Project
import app.versecards.model.SyncedLyrics
import app.versecards.model.TimingSource
import app.versecards.sync.LyricsSignature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UndoMergeTest {
    private val a = Card("a", listOf("one", "two"))
    private val b = Card("b", listOf("three"))
    private val base = Project(id = "p", lyrics = "one\ntwo\n\nthree", cards = listOf(a, b))
    private val importedLyrics = "Imported lyrics"
    private val importedOrigin = LyricsOrigin(
        provider = "lrclib", recordId = 2, trackName = "Imported title", artistName = "Imported artist",
    )
    private val importedSync = SyncedLyrics(
        lrc = "[00:02.00]$importedLyrics",
        source = TimingSource.LRCLIB,
        lyricsSignature = LyricsSignature.of(importedLyrics),
    )
    private val imported = base.copy(
        title = importedOrigin.trackName,
        artist = importedOrigin.artistName,
        lyrics = importedLyrics,
        lyricsOrigin = importedOrigin,
        syncedLyrics = importedSync,
    )

    @Test fun revertsTheChangedFieldWhenUntouchedSince() {
        val after = base.copy(cards = listOf(a)) // "delete card"
        assertEquals(base.cards, UndoMerge.revert(after, base, after)!!.cards)
    }

    @Test fun keepsUnrelatedLaterEdits() {
        val after = base.copy(cards = listOf(a)) // delete card b
        val current = after.copy(lyrics = "new lyrics typed later", title = "Later title", globalStyle = CardStyle(fontSizePx = 90f))
        val restored = UndoMerge.revert(current, base, after)!!
        assertEquals(base.cards, restored.cards)
        assertEquals("new lyrics typed later", restored.lyrics)
        assertEquals("Later title", restored.title)
        assertEquals(90f, restored.globalStyle.fontSizePx, 0f)
    }

    @Test fun refusesWhenTheChangedFieldWasEditedSince() {
        val after = base.copy(cards = listOf(a))
        val current = after.copy(cards = listOf(a.copy(lines = listOf("one", "two edited"))))
        assertNull("undo must not discard later card edits", UndoMerge.revert(current, base, after))
    }

    @Test fun editedFlagNeverBlocksUndo() {
        val after = base.copy(cards = listOf(a), cardsEditedSinceGeneration = true)
        val current = after.copy(cardsEditedSinceGeneration = false)
        val restored = UndoMerge.revert(current, base, after)!!
        assertEquals(base.cards, restored.cards)
    }

    @Test fun undoImport_restoresLyricsOriginAndSyncedLyrics() {
        assertEquals(base, UndoMerge.revert(current = imported, before = base, after = imported))
    }

    @Test fun undoImport_overEarlierImport_restoresPreviousOrigin() {
        val before = base.copy(
            title = imported.title,
            artist = imported.artist,
            lyricsOrigin = importedOrigin.copy(recordId = 1),
            syncedLyrics = importedSync.copy(
                lrc = "[00:01.00]one\n[00:02.00]two\n[00:03.00]three",
                lyricsSignature = LyricsSignature.of(base.lyrics),
            ),
        )
        assertEquals(before, UndoMerge.revert(current = imported, before = before, after = imported))
    }

    @Test fun undo_conflictWhenSyncedLyricsChangedSince() {
        val current = imported.copy(syncedLyrics = importedSync.copy(lrc = "[00:03.00]$importedLyrics"))
        assertNull(UndoMerge.revert(current = current, before = base, after = imported))
    }

    @Test fun undo_conflictWhenLyricsOriginChangedSince() {
        val current = imported.copy(lyricsOrigin = importedOrigin.copy(recordId = 3))
        assertNull(UndoMerge.revert(current = current, before = base, after = imported))
    }

    @Test fun undoImport_keepsUnicodeIntact() {
        val before = base.copy(title = "Пісня 👩🏽‍🎤", artist = "Співачка", lyrics = "Сонце сходить 🇺🇦")
        val restored = requireNotNull(UndoMerge.revert(current = imported, before = before, after = imported))
        assertEquals(before.title, restored.title)
        assertEquals(before.artist, restored.artist)
        assertEquals(before.lyrics, restored.lyrics)
    }
}
