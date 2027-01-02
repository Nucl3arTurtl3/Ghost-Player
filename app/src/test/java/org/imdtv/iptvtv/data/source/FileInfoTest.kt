package org.imdtv.iptvtv.data.source

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class FileInfoTest {
    private fun read(s: String) = fileInfo(Json.parseToJsonElement(s) as JsonObject, "mkv")
    private fun FileInfo.say() = lines(Locale.ENGLISH).joinToString(" | ") { it.second }

    @Test fun aPanelsOwnWords() {
        val f = read("""{"duration_secs":"7200","bitrate":18200,"video":{"codec_name":"hevc","width":3840,"height":"1600","avg_frame_rate":"24000/1001","color_transfer":"smpte2084"},
            "audio":{"codec_name":"eac3","channels":6,"tags":{"language":"ger"}}}""")!!
        assertTrue(f.enough); assertEquals("3840 × 1600  (4K) | HDR10 | 23.98 fps | H.265 (HEVC) | German, Dolby Digital Plus, 5.1 | 2:00:00 | 18.2 Mbps | MKV", f.say())
    }
    @Test fun nothingIsGuessed() {
        assertNull(read("""{"video":[],"audio":[],"bitrate":0}""")); assertNull(read("""{"name":"x"}"""))
        assertNull(read("""{"video":{"codec_name":"mjpeg","width":600,"height":900}}"""))
        val f = read("""{"video":{"codec_name":"h264","height":0,"width":0,"avg_frame_rate":"0/0"},"audio":{"codec_name":"aac","channels":2,"tags":{"language":"und"}}}""")!!
        assertFalse(f.enough); assertEquals("H.264 (AVC) | AAC, Stereo | MKV", f.say())
    }
    @Test fun theFileFillsTheGaps() {
        val f = FileInfo(width = 1920, height = 800, seconds = 100).or(FileInfo(width = 1, video = "video/avc", sounds = listOf(Sound("audio/eac3-joc", 6, "en"), Sound("audio/ac3", 6, "fre")), subtitles = listOf("eng", "spa", "en"), bytes = 125_000_000))
        assertEquals("1920 × 800  (1080p) | H.264 (AVC) | English, Dolby Atmos, 5.1\nFrench, Dolby Digital, 5.1 | English, Spanish | 125 MB | 1:40 | 10.0 Mbps", f.say())
    }
    @Test fun theRowAbovePlay() {
        val f = FileInfo(3840, 1600, 23.976, "hevc", "HDR10", listOf(Sound("aac", 2, "en"), Sound("eac3", 6, "en")), listOf("en"), 8_400_000_000, null, 7200)
        assertEquals(listOf("4K", "HDR10", "H.265", "5.1", "8.4 GB"), f.short(locale = Locale.ENGLISH)); assertEquals("2:00:00", f.short(true, Locale.ENGLISH).last())
        assertEquals(emptyList<String>(), FileInfo().short()); assertEquals(listOf("1080p"), FileInfo(height = 1080).short())
        assertEquals(f, Json.decodeFromString(FileInfo.serializer(), Json.encodeToString(FileInfo.serializer(), f)))
    }
    @Test fun dolbyVisionAndSizes() {
        assertEquals("Dolby Vision", read("""{"video":{"codec_name":"hevc","width":3840,"height":2160,"side_data_list":[{"side_data_type":"DOVI configuration record"}]}}""")!!.range)
        assertEquals(listOf("SD", "720p", "1080p", "1440p", "4K"), listOf(720 to 576, 1280 to 534, 1440 to 1080, 2560 to 1440, 3840 to 1606).map { sizeName(it.first, it.second) })
    }
}
