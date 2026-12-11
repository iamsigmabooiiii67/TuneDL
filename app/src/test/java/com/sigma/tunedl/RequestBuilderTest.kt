package com.sigma.tunedl

import com.sigma.tunedl.core.AudioPreset
import com.sigma.tunedl.core.DownloadSpec
import com.sigma.tunedl.core.FormatOption
import com.sigma.tunedl.core.LyricsRepo
import com.sigma.tunedl.core.VideoPreset
import com.sigma.tunedl.core.mimeByExtension
import com.sigma.tunedl.core.YtRequestBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestBuilderTest {

    private fun spec(
        isVideo: Boolean = false,
        audio: AudioPreset? = AudioPreset.OPUS_BEST,
        video: VideoPreset? = null,
        custom: FormatOption? = null,
        embedThumb: Boolean = true,
    ) = DownloadSpec(
        url = "https://www.youtube.com/watch?v=abc123",
        isVideo = isVideo,
        audioPreset = audio,
        videoPreset = video,
        customFormat = custom,
        embedThumbnail = embedThumb,
    )

    @Test
    fun opusPresetRemuxesToOpusContainer() {
        // audio/webm is rejected by Samsung MediaStore ("Unsupported MIME
        // type audio/webm"), so the opus preset remuxes to .opus instead of
        // copying the raw webm stream.
        val args = YtRequestBuilder.downloadArgs(spec(), "/tmp/%(title)s.%(ext)s")
        assertTrue(args.contains("-x"))
        assertEquals("opus", args[args.indexOf("--audio-format") + 1])
        assertEquals("0", args[args.indexOf("--audio-quality") + 1])
        assertEquals("bestaudio/best", args[args.indexOf("-f") + 1])
        assertTrue(args.contains("--embed-thumbnail"))
        assertTrue(args.contains("--no-playlist"))
        assertTrue(args.contains("--force-overwrites"))
    }

    @Test
    fun mp3PresetExtractsAt320() {
        val args = YtRequestBuilder.downloadArgs(spec(audio = AudioPreset.MP3_320), "/tmp/o")
        val i = args.indexOf("--audio-format")
        assertTrue(i >= 0)
        assertEquals("mp3", args[i + 1])
        assertEquals("320K", args[args.indexOf("--audio-quality") + 1])
    }

    @Test
    fun videoPresetMergesToMp4() {
        val args = YtRequestBuilder.downloadArgs(
            spec(isVideo = true, audio = null, video = VideoPreset.MP4_1080), "/tmp/o",
        )
        assertTrue(args.contains("--merge-output-format"))
        assertTrue(args.joinToString(" ").contains("height<=1080"))
    }

    @Test
    fun customVideoOnlyFormatMergesWithBestAudio() {
        val fmt = FormatOption(
            id = "137", ext = "mp4", note = null, vcodec = "avc1", acodec = "none",
            abr = null, tbr = 4000, width = 1920, height = 1080, fileSizeApprox = null,
        )
        val args = YtRequestBuilder.downloadArgs(spec(custom = fmt), "/tmp/o")
        assertEquals("137+ba", args[args.indexOf("-f") + 1])
    }

    @Test
    fun customAudioOnlyFormatDownloadsAsIs() {
        val fmt = FormatOption(
            id = "251", ext = "webm", note = null, vcodec = null, acodec = "opus",
            abr = 160, tbr = null, width = null, height = null, fileSizeApprox = null,
        )
        val args = YtRequestBuilder.downloadArgs(spec(custom = fmt), "/tmp/o")
        assertEquals("251", args[args.indexOf("-f") + 1])
        assertFalse(args.contains("-x"))
    }

    @Test
    fun cookiesFormatOverrideAndExtractorArgsAreEmitted() {
        val s = spec().copy(
            cookiesPath = "/data/cookies.txt",
            formatOverride = "ba[ext=m4a]/bestaudio/best",
            extractorArgs = "youtube:player_client=ios,android_vr",
        )
        val args = YtRequestBuilder.downloadArgs(s, "/tmp/o")
        assertEquals("/data/cookies.txt", args[args.indexOf("--cookies") + 1])
        assertEquals(
            "ba[ext=m4a]/bestaudio/best",
            args[args.indexOf("-f") + 1],
        )
        assertTrue(args.contains("youtube:player_client=ios,android_vr"))
        assertEquals("3", args[args.indexOf("--retries") + 1])
    }

    @Test
    fun webmMimeDependsOnKind() {
        // Regression: opus audio in a webm container was classified as
        // video/webm and MediaStore rejected the Music/ insert silently.
        assertEquals("audio/webm", mimeByExtension("webm", isVideo = false))
        assertEquals("video/webm", mimeByExtension("webm", isVideo = true))
        assertEquals("audio/opus", mimeByExtension("opus", isVideo = false))
        assertEquals("audio/mpeg", mimeByExtension("mp3", isVideo = false))
        assertEquals(null, mimeByExtension("xyz", isVideo = false))
    }

    @Test
    fun searchParserSkipsJunkLines() {
        val lines = listOf(
            "not json",
            """{"id":"abc123","title":"Song","uploader":"Artist","duration":213,"url":"abc123","thumbnails":[{"url":"http://x/1.jpg"},{"url":"http://x/2.jpg"}]}""",
            """{"id":"","title":"","url":""}""",
        )
        val hits = YtRequestBuilder.parseSearchLines(lines)
        assertEquals(1, hits.size)
        assertEquals("https://www.youtube.com/watch?v=abc123", hits[0].url)
        assertEquals("http://x/2.jpg", hits[0].thumbnail)
    }

    @Test
    fun vttConvertsAndDedupes() {
        val vtt = """
            WEBVTT
            Kind: captions
            Language: en

            00:00:00.000 --> 00:00:02.000 align:start position:0%
            <c>Hello</c> world

            00:00:02.000 --> 00:00:04.000 align:start position:0%
            Hello world

            00:00:04.000 --> 00:00:06.000
            Second line
        """.trimIndent()
        assertEquals("Hello world\nSecond line", YtRequestBuilder.vttToText(vtt))
    }

    @Test
    fun lrcParsesTimestampsAndFindsActiveLine() {
        val lrc = """
            [00:12.50]First line
            [00:15.00]Second line
            [01:05.5]Third line
            plain text without timestamp
            [00:20.000]
        """.trimIndent()
        val lines = LyricsRepo.parseLrc(lrc)
        assertEquals(4, lines.size)
        assertEquals(12_500L, lines[0].timeMs)
        assertEquals("", lines[2].text)
        assertEquals("Third line", lines[3].text)
        assertEquals(-1, LyricsRepo.activeLrcIndex(lines, 0))
        assertEquals(0, LyricsRepo.activeLrcIndex(lines, 13_000))
        assertEquals(1, LyricsRepo.activeLrcIndex(lines, 19_999))
        assertEquals(3, LyricsRepo.activeLrcIndex(lines, 66_000))
    }

    @Test
    fun lrcParsePlainTextIsEmpty() {
        assertTrue(LyricsRepo.parseLrc("just lyrics\nno timestamps").isEmpty())
    }

    @Test
    fun htmlStripKeepsLyricsText() {
        val html = """
            <html><head><style>.x{color:red}</style><script>bad()</script></head>
            <body><div class="lyrics"><p>Line one<br>Line two &amp; more</p><p>&#39;Cause</p></div></body></html>
        """.trimIndent()
        val text = LyricsRepo.stripHtml(html)
        assertTrue(text.contains("Line one"))
        assertTrue(text.contains("Line two & more"))
        assertTrue(text.contains("'Cause"))
        assertFalse(text.contains("bad()"))
    }
}
