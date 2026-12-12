package app.droidpilot

object VideoAudioPolicy {
    fun supports(mimeType: String?): Boolean =
        mimeType.equals("audio/mp4a-latm", ignoreCase = true)

    fun withinTranscriptionLimit(byteCount: Long): Boolean =
        byteCount in 1L..AudioTranscriptionClient.MAX_AUDIO_BYTES.toLong()
}
