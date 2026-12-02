package app.versecards.video

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.versecards.model.AspectRatio
import app.versecards.model.Background
import app.versecards.model.Card
import app.versecards.model.CardStyle
import app.versecards.model.Project
import app.versecards.model.VideoLayout
import app.versecards.model.VideoSettings
import app.versecards.model.VideoTransition
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Draws real frames into a Bitmap (real Canvas, real text layout) and checks pixels and frame keys.
 * Timeline used throughout: intro 0..1000, card 0 1000..3000, card 1 3000..5000, card 2 5000..8500.
 */
@RunWith(AndroidJUnit4::class)
class VideoFrameComposerTest {
    private val bgColor = 0xFF204080.toInt()
    private val bgImage = Background.Image(fileName = "unused.png")
    private val composers = mutableListOf<VideoFrameComposer>()
    private val bitmaps = mutableListOf<Bitmap>()

    private val cards = listOf(
        Card("a", listOf("First card line")),
        Card("b", listOf("Second card line goes here")),
        Card("c", listOf("Third")),
    )

    @After
    fun tearDown() {
        composers.forEach { it.release() }
        bitmaps.forEach { it.recycle() }
    }

    private fun project(
        aspect: AspectRatio = AspectRatio.SQUARE_1_1,
        layout: VideoLayout = VideoLayout.SQUARE_IN_VERTICAL,
        transition: VideoTransition = VideoTransition.CUT,
        slowZoom: Boolean = false,
        watermark: String = "",
        background: Background = Background.Solid(bgColor.toLong() and 0xFFFFFFFFL),
    ) = Project(
        id = "frame-test",
        title = "Song",
        artist = "Artist",
        cards = cards,
        aspectRatio = aspect,
        globalStyle = CardStyle.BAND_PRESET.copy(backgroundDim = 0f),
        background = background,
        watermark = watermark,
        video = VideoSettings(
            cardTimings = mapOf("a" to 1000L, "b" to 3000L, "c" to 5000L),
            layout = layout,
            transition = transition,
            transitionMs = 250,
            slowZoom = slowZoom,
        ),
    )

    private fun composer(p: Project, backgroundBitmap: Bitmap? = null): VideoFrameComposer {
        val timeline = VideoTimeline.build(p.cards, p.video)
        return VideoFrameComposer(p, timeline, backgroundBitmap).also { composers += it }
    }

    private fun frame(c: VideoFrameComposer, timeMs: Long): Bitmap {
        val bmp = Bitmap.createBitmap(c.width, c.height, Bitmap.Config.ARGB_8888)
        bitmaps += bmp
        c.drawFrame(Canvas(bmp), timeMs)
        return bmp
    }

    private fun pixels(bmp: Bitmap, x: Int = 0, y: Int = 0, w: Int = bmp.width - x, h: Int = bmp.height - y): IntArray {
        val out = IntArray(w * h)
        bmp.getPixels(out, 0, w, x, y, w, h)
        return out
    }

    /** Top of the 1080x1080 card inside the 1080x1920 letterbox frame. */
    private val cardTop = (VideoSettings.VIDEO_HEIGHT - 1080) / 2

    /** Rows of the image area (above the 150 px band) of a square card whose top is at [top]. */
    private fun imageAreaPixels(bmp: Bitmap, top: Int = cardTop) = pixels(bmp, 0, top, 1080, 1080 - 150 - 1)

    private fun countNonBackground(px: IntArray) = px.count { it != bgColor }

    @Test
    fun squareInVertical_frameIs1080x1920WithBlackBarsAndCentredCard() {
        val c = composer(project())
        assertEquals(1080, c.width)
        assertEquals(1920, c.height)
        val bmp = frame(c, 2000)
        assertEquals(1080, bmp.width)
        assertEquals(1920, bmp.height)

        val above = pixels(bmp, 0, 0, 1080, cardTop)
        val below = pixels(bmp, 0, cardTop + 1080, 1080, 1920 - cardTop - 1080)
        assertTrue("rows above the card must be black", above.all { it == Color.BLACK })
        assertTrue("rows below the card must be black", below.all { it == Color.BLACK })
        assertEquals("card area shows the background colour", bgColor, bmp.getPixel(5, cardTop + 5))
        assertEquals(bgColor, bmp.getPixel(1074, cardTop + 5))
    }

    @Test
    fun fullFrame_frameSizeEqualsProjectCanvasFor9x16And1x1() {
        for (aspect in listOf(AspectRatio.PORTRAIT_9_16, AspectRatio.SQUARE_1_1)) {
            val c = composer(project(aspect = aspect, layout = VideoLayout.FULL_FRAME))
            assertEquals(aspect.widthPx, c.width)
            assertEquals(aspect.heightPx, c.height)
            val bmp = frame(c, 2000)
            assertEquals(aspect.widthPx, bmp.width)
            assertEquals(aspect.heightPx, bmp.height)
            assertEquals("whole frame is the card: corner is background for $aspect", bgColor, bmp.getPixel(5, 5))
            assertEquals(bgColor, bmp.getPixel(aspect.widthPx - 6, 5))
        }
    }

    @Test
    fun intro_showsBackgroundAndBandButNoLyricHighlight() {
        val c = composer(project())
        val intro = frame(c, 500)
        val card = frame(c, 1500)

        assertEquals("intro image area is plain background", 0, countNonBackground(imageAreaPixels(intro)))
        assertTrue("a lyric card draws highlight bar and text in the image area", countNonBackground(imageAreaPixels(card)) > 0)
        // The band is present in the intro (black band colour, not the background).
        assertEquals(Color.BLACK, intro.getPixel(5, cardTop + 1075))
        assertEquals(bgColor, intro.getPixel(5, cardTop + 5))
    }

    @Test
    fun cut_frameKeyStableInsideSegmentAndChangesAtBoundary() {
        val c = composer(project())
        assertEquals(c.frameKey(1500), c.frameKey(2500))
        assertEquals(c.frameKey(3000), c.frameKey(4500))
        assertNotEquals(c.frameKey(2999), c.frameKey(3000))
        assertNotEquals(c.frameKey(999), c.frameKey(1000))
        assertNotEquals(c.frameKey(4999), c.frameKey(5000))
    }

    @Test
    fun cut_oneMsBeforeBoundaryShowsPreviousCardAndOneMsAfterShowsNext() {
        val c = composer(project())
        val card0 = pixels(frame(c, 2000))
        val card1 = pixels(frame(c, 4000))
        val before = pixels(frame(c, 2999))
        val after = pixels(frame(c, 3001))

        assertFalse("sanity: the two cards render differently", card0.contentEquals(card1))
        assertTrue("2999 ms is still card 0", before.contentEquals(card0))
        assertTrue("3001 ms is already card 1", after.contentEquals(card1))
        // A single transition boundary from the intro too.
        assertTrue(pixels(frame(c, 1001)).contentEquals(card0))
    }

    @Test
    fun crossfade_frameHalfwayThroughFadeDiffersFromBothNeighbouringCards() {
        val c = composer(project(transition = VideoTransition.CROSSFADE))
        val prev = pixels(frame(c, 2900))      // before the fade: card 0 only
        val next = pixels(frame(c, 3500))      // after the fade: card 1 only
        val mid = pixels(frame(c, 3125))       // halfway through the 250 ms fade

        assertFalse("sanity: the cards differ", prev.contentEquals(next))
        assertFalse("mid-fade frame must differ from the previous card", mid.contentEquals(prev))
        assertFalse("mid-fade frame must differ from the next card", mid.contentEquals(next))
        assertNotEquals("each frame inside the fade is unique", c.frameKey(3100), c.frameKey(3125))
    }

    @Test
    fun slowZoom_changesBackgroundPixelsOverASegmentAndOffKeepsThemEqual() {
        val stripes = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888).also { bitmaps += it }
        val canvas = Canvas(stripes)
        val paint = Paint()
        for (i in 0 until 20) {
            paint.color = if (i % 2 == 0) Color.RED else Color.BLUE
            canvas.drawRect(i * 20f, 0f, i * 20f + 20f, 400f, paint)
        }
        // Compare the top strip of the image area: lyrics sit at the bottom of the card, away from it.
        fun topStrip(bmp: Bitmap) = pixels(bmp, 0, cardTop, 1080, 200)

        val zoomOn = composer(project(slowZoom = true, background = bgImage), stripes)
        val startOn = topStrip(frame(zoomOn, 1000))
        val endOn = topStrip(frame(zoomOn, 2999))
        assertFalse("zoom on: background changes between segment start and end", startOn.contentEquals(endOn))

        val zoomOff = composer(project(slowZoom = false, background = bgImage), stripes)
        val startOff = topStrip(frame(zoomOff, 1000))
        val endOff = topStrip(frame(zoomOff, 2999))
        assertTrue("zoom off: background is identical", startOff.contentEquals(endOff))
    }

    @Test
    fun watermark_isDrawnInImageAreaAboveBandAndAbsentWithoutOne() {
        // Centre of the image area: x 340..740, y 415..515 of the card; lyrics and band are far from it.
        fun centre(bmp: Bitmap) = pixels(bmp, 340, cardTop + 415, 400, 100)

        val without = frame(composer(project()), 1500)
        assertEquals("no watermark: centre of the image area is plain background", 0, countNonBackground(centre(without)))

        val withMark = frame(composer(project(watermark = "loki")), 1500)
        assertTrue("watermark pixels appear in the image area", countNonBackground(centre(withMark)) > 0)
        // The band below is unaffected by the watermark.
        assertTrue(
            pixels(without, 0, cardTop + 1080 - 140, 1080, 140)
                .contentEquals(pixels(withMark, 0, cardTop + 1080 - 140, 1080, 140)),
        )
    }

    @Test
    fun release_canBeCalledTwiceWithoutCrashing() {
        val c = composer(project())
        frame(c, 1500) // fill the layer cache
        frame(c, 4000)
        c.release()
        c.release()
    }
}
