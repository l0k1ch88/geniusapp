package app.versecards.data

import app.versecards.model.AspectRatio
import app.versecards.model.Background
import app.versecards.model.Card
import app.versecards.model.CardStyle
import app.versecards.model.FontFamilyOption
import app.versecards.model.GuidePreset
import app.versecards.model.GuideSettings
import app.versecards.model.LabelPosition
import app.versecards.model.Project
import app.versecards.model.SplitMode
import app.versecards.model.SplitSettings
import app.versecards.model.TextAlignment
import app.versecards.model.TextEffect
import app.versecards.model.VerticalPlacement
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FileProjectRepositoryTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun dir() = File(tmp.root, "projects")
    private fun repo() = FileProjectRepository(dir(), Dispatchers.Unconfined)

    private fun fullProject(id: String = "p1", bg: Background = Background.Image("bg.jpg", 1.5f, 0.25f, -0.5f, 0xFF123456)) = Project(
        id = id,
        title = "Ще не вмерла",
        artist = "Артист 🇺🇦",
        lyrics = "Ще не вмерла України і слава, і воля\n👩‍👩‍👧 \"quotes\" \\ back\n\n[Chorus]\nla",
        splitSettings = SplitSettings(SplitMode.MANUAL, 3, true, listOf(0, 2, 5)),
        cards = listOf(
            Card("c1", listOf("Ще не вмерла України і слава, і воля", "👩‍👩‍👧")),
            Card("c2", listOf("[Chorus]", "la"), styleOverride = CardStyle(
                fontSizePx = 80f, lineSpacing = 1.1f, fontFamily = FontFamilyOption.SERIF,
                textColor = 0xFFFF0000, textAlignment = TextAlignment.CENTER,
                verticalPlacement = VerticalPlacement.BOTTOM, textEffect = TextEffect.PANEL,
                showLabel = false, labelPosition = LabelPosition.TOP,
            )),
            Card("c3", listOf("")),
        ),
        generatedSignature = "abc123",
        cardsEditedSinceGeneration = true,
        aspectRatio = AspectRatio.LANDSCAPE_16_9,
        globalStyle = CardStyle(fontSizePx = 72f, marginLeft = 0.1f, backgroundBlur = 0.4f),
        background = bg,
        guides = GuideSettings(enabled = false, preset = GuidePreset.CUSTOM, top = 0.2f, bottom = 0.3f, left = 0.01f, right = 0.02f),
        createdAt = 1000L,
        updatedAt = 2000L,
    )

    @Test fun roundTripFullProjectThroughNewInstanceAndRefresh() = runTest {
        val p = fullProject()
        repo().save(p)

        val second = repo()
        assertEquals(p, second.load("p1"))
        second.refresh()
        assertEquals(listOf(p), second.projects.value)
    }

    @Test fun roundTripEachBackgroundSubtype() = runTest {
        val backgrounds = listOf(
            Background.Solid(0xFF00FF00),
            Background.Gradient(0xFF000000, 0xFFFFFFFF, 45f),
            Background.Image("x.png", 2f, 1f, 1f),
        )
        for ((i, bg) in backgrounds.withIndex()) {
            val p = fullProject("bg$i", bg)
            repo().save(p)
            assertEquals(p, repo().load("bg$i"))
        }
    }

    @Test fun roundTripAspectRatios() = runTest {
        for (ar in AspectRatio.values()) {
            val p = fullProject("ar_${ar.name}").copy(aspectRatio = ar)
            repo().save(p)
            assertEquals(ar, repo().load(p.id)!!.aspectRatio)
        }
    }

    @Test fun encodeDecodeDirect() {
        val p = fullProject()
        assertEquals(p, ProjectJson.decode(ProjectJson.encode(p)))
    }

    @Test fun loadMissingReturnsNull() = runTest {
        assertNull(repo().load("nope"))
    }

    @Test fun overwriteSave() = runTest {
        val r = repo()
        r.save(fullProject().copy(title = "one", updatedAt = 1))
        r.save(fullProject().copy(title = "two", updatedAt = 2))
        assertEquals("two", repo().load("p1")!!.title)
        assertEquals(1, r.projects.value.size)
        assertEquals("two", r.projects.value[0].title)
        assertEquals(1, dir().listFiles { f -> f.name.endsWith(".json") }!!.size)
        assertFalse(File(dir(), "p1.json.tmp").exists())
    }

    @Test fun deleteRemovesFileAndListEntry() = runTest {
        val r = repo()
        r.save(fullProject("a"))
        r.save(fullProject("b"))
        r.delete("a")
        assertNull(r.load("a"))
        assertNotNull(r.load("b"))
        assertEquals(listOf("b"), r.projects.value.map { it.id })
        r.delete("does-not-exist")
        assertEquals(listOf("b"), repo().also { it.refresh() }.projects.value.map { it.id })
    }

    @Test fun projectsSortedByUpdatedAtDescending() = runTest {
        val r = repo()
        r.save(fullProject("old").copy(updatedAt = 10))
        r.save(fullProject("new").copy(updatedAt = 30))
        r.save(fullProject("mid").copy(updatedAt = 20))
        assertEquals(listOf("new", "mid", "old"), r.projects.value.map { it.id })
        val fresh = repo()
        fresh.refresh()
        assertEquals(listOf("new", "mid", "old"), fresh.projects.value.map { it.id })
        r.save(fullProject("old").copy(updatedAt = 99))
        assertEquals("old", r.projects.value.first().id)
    }

    @Test fun corruptFileIsSkippedAndRenamed() = runTest {
        val r = repo()
        r.save(fullProject("good"))
        File(dir(), "bad.json").writeText("{ this is not json")
        val fresh = repo()
        fresh.refresh()
        assertEquals(listOf("good"), fresh.projects.value.map { it.id })
        assertFalse(File(dir(), "bad.json").exists())
        assertTrue(File(dir(), "bad.json.corrupt").exists())
    }

    @Test fun corruptFileOnDirectLoadReturnsNullAndIsRenamed() = runTest {
        dir().mkdirs()
        File(dir(), "broken.json").writeText("")
        assertNull(repo().load("broken"))
        assertTrue(File(dir(), "broken.json.corrupt").exists())
    }

    @Test fun unknownJsonKeysIgnored() = runTest {
        val json = ProjectJson.encode(fullProject("u1")).replaceFirst("{", "{\"futureField\":{\"x\":1},")
        dir().mkdirs()
        File(dir(), "u1.json").writeText(json, Charsets.UTF_8)
        val loaded = repo().load("u1")
        assertEquals(fullProject("u1"), loaded)
    }

    @Test fun minimalJsonUsesDefaults() = runTest {
        dir().mkdirs()
        File(dir(), "m.json").writeText("""{"id":"m"}""")
        val p = repo().load("m")!!
        assertEquals(Project(id = "m"), p)
    }

    @Test fun invalidIdIsRejected() = runTest {
        try {
            repo().load("../evil")
            org.junit.Assert.fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            // expected
        }
    }
}
