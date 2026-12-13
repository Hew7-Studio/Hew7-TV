package dev.hew7.tv.core.guide

import dev.hew7.tv.core.provider.ProviderError
import dev.hew7.tv.core.provider.ProviderException
import dev.hew7.tv.core.provider.m3u.M3uParser
import okio.Buffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class Collect : GuideSink {
    val names = mutableListOf<Pair<String, String>>()
    val programmes = mutableListOf<Programme>()
    override fun channelName(id: String, name: String) { names += id to name }
    override fun programme(programme: Programme) { programmes += programme }
}

private fun parse(xml: String, from: Long = 0, until: Long = Long.MAX_VALUE): Pair<Collect, GuideSummary> {
    val sink = Collect()
    val summary = XmltvParser(sink, from, until).parse(Buffer().writeUtf8(xml))
    return sink to summary
}

class XmltvParserTest {

    private val sample = """
        <?xml version="1.0" encoding="UTF-8"?>
        <!DOCTYPE tv SYSTEM "xmltv.dtd">
        <!-- generated -->
        <tv generator-info-name="x">
          <channel id="BBCOne.uk">
            <display-name lang="en">BBC One</display-name>
            <display-name>BBC 1</display-name>
            <icon src="https://example.com/a.png"/>
          </channel>
          <programme start="20261027180000 +0000" stop="20261027183000 +0000" channel="BBCOne.uk">
            <title lang="en">News &amp; Weather</title>
            <sub-title>Ignored</sub-title>
            <desc><![CDATA[Headlines <live> & more]]></desc>
            <credits><actor>Someone</actor></credits>
          </programme>
          <programme start="20261027183000 +0100" stop="20261027190000 +0100" channel="bbcone.uk">
            <title>Quiz &#x1F600; &#65;</title>
          </programme>
        </tv>
    """.trimIndent()

    @Test
    fun readsChannelsAndProgrammes() {
        val (sink, summary) = parse(sample)
        assertEquals(listOf("bbcone.uk" to "BBC One", "bbcone.uk" to "BBC 1"), sink.names)
        assertEquals(1, summary.channels)
        assertEquals(2, summary.programmes)
        val first = sink.programmes[0]
        assertEquals("bbcone.uk", first.channel)
        assertEquals(1_793_124_000L, first.start)
        assertEquals(1800L, first.stop - first.start)
        assertEquals("News & Weather", first.title)
        assertEquals("Headlines <live> & more", first.description)
        val second = sink.programmes[1]
        assertEquals("Quiz 😀 A", second.title)
        assertNull(second.description)
        // +0100 means an hour earlier in UTC.
        assertEquals(1_793_124_000L + 1800 - 3600, second.start)
    }

    @Test
    fun dropsProgrammesOutsideTheWindow() {
        val (sink, _) = parse(sample, from = 1_793_124_000L + 1800, until = Long.MAX_VALUE)
        // The first ends exactly at the window start; the second (17:30 UTC) ended before it.
        assertTrue(sink.programmes.isEmpty())
    }

    @Test
    fun ignoresEntityDefinitionsAndNeverExpandsThem() {
        val xml = """
            <?xml version="1.0"?>
            <!DOCTYPE tv [
              <!ENTITY xxe SYSTEM "file:///etc/passwd">
              <!ENTITY a "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaa">
              <!ENTITY b "&a;&a;&a;&a;&a;&a;&a;&a;&a;&a;">
            ]>
            <tv>
              <programme start="20261027180000" stop="20261027183000" channel="c">
                <title>&xxe;&b;</title>
              </programme>
            </tv>
        """.trimIndent()
        val (sink, _) = parse(xml)
        assertEquals("&xxe;&b;", sink.programmes.single().title)
    }

    @Test
    fun skipsBrokenProgrammes() {
        val xml = """
            <tv>
              <programme start="bad" stop="20261027183000" channel="c"><title>A</title></programme>
              <programme start="20261027183000" stop="20261027180000" channel="c"><title>B</title></programme>
              <programme start="20261027180000" stop="20261027183000"><title>C</title></programme>
              <programme start="20261027180000" stop="20261027183000" channel="c"></programme>
              <programme start="20261027180000" stop="20261027183000" channel="c"><title>Good</title></programme>
            </tv>
        """.trimIndent()
        val (sink, summary) = parse(xml)
        assertEquals(listOf("Good"), sink.programmes.map { it.title })
        assertEquals(4, summary.skipped)
    }

    @Test
    fun capsLongText() {
        val long = "x".repeat(100_000)
        val (sink, _) = parse("<tv><programme start=\"20261027180000\" stop=\"20261027183000\" channel=\"c\"><title>$long</title><desc>$long</desc></programme></tv>")
        val p = sink.programmes.single()
        assertEquals(200, p.title.length)
        assertEquals(1000, p.description!!.length)
    }

    @Test
    fun acceptsQuotedGreaterThanInAttributes() {
        val (sink, _) = parse("<tv><programme channel='a>b' start=\"20261027180000\" stop=\"20261027183000\"><title>T</title></programme></tv>")
        assertEquals("a>b", sink.programmes.single().channel)
    }

    @Test
    fun rejectsSomethingThatIsNotAGuide() {
        assertFailsWith<ProviderException> { parse("<html><body>Not found</body></html>") }
        assertFailsWith<ProviderException> { parse("just text, no markup at all") }
    }

    @Test
    fun rejectsAnEndlessTag() {
        val e = assertFailsWith<ProviderException> { parse("<tv><programme channel=\"" + "a".repeat(20_000)) }
        assertEquals(ProviderError.BAD_RESPONSE, e.error)
    }

    @Test
    fun parsesTimes() {
        assertEquals(0L, XmltvParser.parseXmltvTime("19700101000000 +0000"))
        assertEquals(0L, XmltvParser.parseXmltvTime("197001010000"))
        assertEquals(-3600L + 86_400, XmltvParser.parseXmltvTime("19700102000000 +0100"))
        assertEquals(951_782_400L, XmltvParser.parseXmltvTime("20000229000000"))
        assertNull(XmltvParser.parseXmltvTime("20010229000000"))
        assertNull(XmltvParser.parseXmltvTime("20261327000000"))
        assertNull(XmltvParser.parseXmltvTime("20261027250000"))
        assertNull(XmltvParser.parseXmltvTime("20261027180000 +2500"))
        assertNull(XmltvParser.parseXmltvTime("20261027180000 EST"))
        assertNull(XmltvParser.parseXmltvTime(""))
    }
}

class GuideMatchingTest {
    @Test
    fun namesMatchLoosely() {
        assertEquals(nameKey("BBC One"), nameKey("bbc one HD"))
        assertEquals(nameKey("Sky Sports: Main Event"), nameKey("SKY SPORTS MAIN EVENT FHD"))
        assertEquals("hd", nameKey("HD"))
        assertNull(nameKey("!!!"))
        assertEquals("bbcone.uk", guideKey(" BBCOne.UK "))
    }

    @Test
    fun readsGuideAddressesFromThePlaylistHeader() {
        val urls = M3uParser.guideUrlsOf("#EXTM3U url-tvg=\"https://a.example/g.xml.gz,https://b.example/g.xml\" x-tvg-url=\"ftp://c.example/x\"")
        assertEquals(listOf("a.example", "b.example"), urls.map { it.host })
        assertTrue(M3uParser.guideUrlsOf("#EXTM3U").isEmpty())
    }
}
