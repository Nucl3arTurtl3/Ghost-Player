/*
 * From OpenTV (app.opentv.radio.RadioMarksTest), Copyright (C) 2026 The OpenTV Contributors, GNU General Public License v3.0 or later.
 */
package org.imdtv.iptvtv.data.catalogue

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which channels are radio. Calling a television channel a station would take its picture away. */
class RadioMarksTest {

    @Test
    fun `an Xtream panel's own kinds of stream`() {
        for (radio in listOf("radio_streams", "radio", "Radio_Streams", " radio ")) {
            assertTrue("$radio", RadioMarks.isStream(radio))
        }
        for (other in listOf("live", "created_live", "movie", "", null)) {
            assertFalse("$other", RadioMarks.isStream(other))
        }
    }

    @Test
    fun `the radio attribute of a playlist`() {
        for (yes in listOf("true", "TRUE", "1", "yes", " true ")) {
            assertTrue("$yes", RadioMarks.isMarked(yes))
        }
        for (no in listOf("false", "0", "no", "", null)) {
            assertFalse("$no", RadioMarks.isMarked(no))
        }
    }

    @Test
    fun `categories that are plainly radio, in many languages`() {
        val names = listOf(
            "Radio", "RADIO", "Radios", "UK| RADIO", "UK | Radio HD", "[DE] Radio", "Radio - UK", "BBC Radio", "Radio Stations",
            "Web Radio", "Radio FM/AM", "DAB+ Radio", "UK/Radio", "Radio & Podcasts", "📻 Radio", "### RADIO ###",
            "ᴿᴬᴰᴵᴼ", "𝐑𝐀𝐃𝐈𝐎", "ＲＡＤＩＯ",
            "Rádio", "Rádios Portugal", "Radiosender", "Hörfunk", "Radiozenders", "Radiokanaler", "Radiot", "Raadio",
            "Stacje radiowe", "Rádiók", "Český rozhlas", "Radyo", "TR | Radyolar", "Posturi de radio", "Radio stanice",
            "Радио", "Радиостанции", "Радіо", "RU - РАДИО", "Ραδιόφωνο", "ΡΑΔΙΟΦΩΝΟ", "Ραδιοφωνικοί σταθμοί",
            "راديو", "AR| الراديو", "إذاعة", "إذاعات القرآن", "رادیو", "ریڈیو", "רדיו", "रेडियो", "রেডিও",
            "라디오", "한국라디오", "ラジオ", "广播", "中央广播电台", "電台", "วิทยุ", "રેડિયો", "რადიო", "ռադիո",
        )
        for (name in names) assertTrue("$name", RadioMarks.isCategory(name))
    }

    @Test
    fun `categories that only look like radio, or are not only radio`() {
        val names = listOf(
            "Radio Times TV", "Radio Times", "Radio TV", "TV & Radio", "TV/Radio", "Radio+TV", "Radio Italia TV", "RadioTV",
            "Radio Télévision Suisse", "Radio-Televizija Srbije", "Rádio e Televisão", "Radiotelevisione", "Radio Fernsehen",
            "Радио и телевидение", "Радио ТВ", "Ραδιοτηλεόραση", "Ραδιόφωνο & Τηλεόραση", "الراديو والتلفزيون", "إذاعة وتلفزيون",
            "广播电视", "香港電台電視", "ラジオ・テレビ", "TV라디오", "วิทยุโทรทัศน์",
            "Music & Radio", "Radio Music", "Musik und Radio", "Muziek en Radio", "Müzik Radyo", "Kids & Radio", "Radio and News",
            "Radio y Deportes", "Visual Radio", "Radio Webcams", "Radio 4K",
            "Radiology", "Radiohead", "Radioactive", "Gladiadores", "Eradio", "วิทยาศาสตร์", "Sport", "News", "4", "", "   ", null,
        )
        for (name in names) assertFalse("$name", RadioMarks.isCategory(name))
    }
}
