package com.jumlo.app.data.media

import com.jumlo.app.core.media.MediaCatalog
import com.jumlo.app.core.media.MediaMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FastMediaExtractorTest {

    @Test
    fun extractsVideoIdAcrossYouTubeFormats() {
        assertEquals("dQw4w9WgXcQ", FastMediaExtractor.extractYouTubeVideoId("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", FastMediaExtractor.extractYouTubeVideoId("https://youtu.be/dQw4w9WgXcQ?t=12"))
        assertEquals("abcdef12345", FastMediaExtractor.extractYouTubeVideoId("https://m.youtube.com/shorts/abcdef12345"))
        assertEquals("dQw4w9WgXcQ", FastMediaExtractor.extractYouTubeVideoId("https://www.youtube-nocookie.com/embed/dQw4w9WgXcQ"))
        assertNull(FastMediaExtractor.extractYouTubeVideoId("https://www.youtube.com/@mkbhd"))
        assertNull(FastMediaExtractor.extractYouTubeVideoId("https://www.tiktok.com/@user/video/123"))
    }

    @Test
    fun parsesInnerTubePayloadIntoUsableVideoAndAudioQualities() {
        val sampleJson = """
            {
              "playabilityStatus": {"status": "OK"},
              "videoDetails": {
                "videoId": "dQw4w9WgXcQ",
                "title": "Sample Track",
                "lengthSeconds": "213",
                "author": "Creator",
                "thumbnail": {
                  "thumbnails": [
                    {"url": "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg", "width": 480},
                    {"url": "https://i.ytimg.com/vi/dQw4w9WgXcQ/maxresdefault.jpg", "width": 1280}
                  ]
                }
              },
              "streamingData": {
                "formats": [
                  {
                    "itag": 18,
                    "url": "https://rr1---sn.googlevideo.com/videoplayback?itag=18",
                    "mimeType": "video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"",
                    "width": 640,
                    "height": 360,
                    "fps": 30,
                    "bitrate": 520000,
                    "contentLength": "14000000"
                  }
                ],
                "adaptiveFormats": [
                  {
                    "itag": 137,
                    "url": "https://rr1---sn.googlevideo.com/videoplayback?itag=137",
                    "mimeType": "video/mp4; codecs=\"avc1.640028\"",
                    "width": 1920,
                    "height": 1080,
                    "fps": 30,
                    "averageBitrate": 2400000,
                    "contentLength": "48000000"
                  },
                  {
                    "itag": 140,
                    "url": "https://rr1---sn.googlevideo.com/videoplayback?itag=140",
                    "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"",
                    "averageBitrate": 128000,
                    "contentLength": "3400000"
                  }
                ]
              }
            }
        """.trimIndent()

        val asset = FastMediaExtractor.parseYouTubeInnerTube(sampleJson, "fallback")
        assertNotNull(asset)
        requireNotNull(asset)
        assertEquals("Sample Track", asset.title)
        assertEquals("Creator", asset.uploader)
        assertEquals(213.0, asset.durationSeconds!!, 0.01)
        assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/maxresdefault.jpg", asset.thumbnailUrl)

        val videos = MediaCatalog.choices(asset, MediaMode.VIDEO)
        val audios = MediaCatalog.choices(asset, MediaMode.AUDIO)
        assertTrue(videos.any { it.expectedHeight == 1080 })
        assertTrue(videos.any { it.expectedHeight == 360 })
        assertTrue(audios.any { it.formatIds.contains("140") })
    }

    @Test
    fun rejectsUnplayableOrCipherOnlyPayloadForCleanFallback() {
        val loginRequired = """{"playabilityStatus": {"status": "LOGIN_REQUIRED"}}"""
        assertNull(FastMediaExtractor.parseYouTubeInnerTube(loginRequired, "abc12345678"))
    }
}
