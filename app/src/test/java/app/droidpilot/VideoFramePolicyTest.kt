package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoFramePolicyTest {
    @Test
    fun samplesAtMostFiveEvenlySpacedFramesAcrossVideo() {
        assertEquals(
            listOf(0L, 15_000L, 30_000L, 45_000L, 59_999L),
            VideoFramePolicy.timestamps(60_000L)
        )
    }

    @Test
    fun samplesShortVideosWithoutDuplicateTimestamps() {
        assertEquals(listOf(0L, 500L, 999L), VideoFramePolicy.timestamps(1_000L))
    }

    @Test
    fun rejectsUnknownOrEmptyDuration() {
        assertTrue(VideoFramePolicy.timestamps(0L).isEmpty())
        assertTrue(VideoFramePolicy.timestamps(-1L).isEmpty())
    }

    @Test
    fun doesNotExceedConfiguredFrameLimit() {
        assertEquals(5, VideoFramePolicy.timestamps(3_600_000L).size)
    }

    @Test
    fun formatsFrameTimestampsForVisibleAttachmentLabels() {
        assertEquals("00:00", VideoFramePolicy.formatTimestamp(0L))
        assertEquals("01:01", VideoFramePolicy.formatTimestamp(61_000L))
        assertEquals("1:01:01", VideoFramePolicy.formatTimestamp(3_661_000L))
    }

}
