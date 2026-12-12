package app.droidpilot

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoAudioPolicyTest {
    @Test
    fun onlyAcceptsAacTracksSupportedByAndroidMp4Muxer() {
        assertTrue(VideoAudioPolicy.supports("audio/mp4a-latm"))
        assertFalse(VideoAudioPolicy.supports("audio/opus"))
        assertFalse(VideoAudioPolicy.supports("audio/vorbis"))
        assertFalse(VideoAudioPolicy.supports(null))
    }

    @Test
    fun rejectsEmptyAndOversizedExtractedAudio() {
        assertFalse(VideoAudioPolicy.withinTranscriptionLimit(0L))
        assertTrue(VideoAudioPolicy.withinTranscriptionLimit(1L))
        assertTrue(VideoAudioPolicy.withinTranscriptionLimit(12L * 1024L * 1024L))
        assertFalse(VideoAudioPolicy.withinTranscriptionLimit(12L * 1024L * 1024L + 1L))
    }
}
