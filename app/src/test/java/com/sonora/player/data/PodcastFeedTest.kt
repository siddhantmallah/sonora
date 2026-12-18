package com.sonora.player.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.kxml2.io.KXmlParser

/** The feed reader against the shapes real podcast feeds come in. */
class PodcastFeedTest {
    private val stub = Podcast("https://example.com/feed.xml", "Stub title", null, "https://example.com/apple.jpg")

    private val rss = "\uFEFF\n" + """<?xml version="1.0" encoding="UTF-8"?>
<rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd" xmlns:content="http://purl.org/rss/1.0/modules/content/" xmlns:atom="http://www.w3.org/2005/Atom">
  <channel>
    <atom:link href="https://example.com/feed.xml" rel="self" type="application/rss+xml"/>
    <title>The Daily Thing</title>
    <link>https://example.com</link>
    <description><![CDATA[<p>News, <b>daily</b>.</p>]]></description>
    <itunes:author>Example Media</itunes:author>
    <itunes:image href="https://example.com/show.jpg"/>
    <itunes:category text="News"><itunes:category text="Daily News"/></itunes:category>
    <item>
      <title>Older one</title>
      <itunes:title>Older one</itunes:title>
      <guid isPermaLink="false">ep-1</guid>
      <pubDate>Mon, 14 Dec 2026 05:00:00 +0000</pubDate>
      <enclosure url="https://cdn.example.com/1.mp3" length="123" type="audio/mpeg"/>
      <itunes:duration>45:30</itunes:duration>
      <description>Plain &amp; simple&nbsp;notes &rsquo;n stuff</description>
    </item>
    <item>
      <title>Newer one</title>
      <guid>ep-2</guid>
      <pubDate>Wed, 16 Dec 2026 05:00:00 GMT</pubDate>
      <enclosure url="https://cdn.example.com/2.mp3" type="audio/mpeg"/>
      <itunes:duration>3725</itunes:duration>
      <itunes:image href="https://example.com/ep2.jpg"/>
      <content:encoded><![CDATA[<p>Line one</p><p>Line two &#8211; dash</p>]]></content:encoded>
      <description>short</description>
    </item>
    <item>
      <title>No audio, skipped</title>
      <guid>ep-3</guid>
    </item>
  </channel>
</rss>"""

    @Test
    fun readsAnRssFeed() {
        val show = PodcastFeed.parse(stub, rss, KXmlParser())
        assertEquals("The Daily Thing", show.podcast.title)
        assertEquals("Example Media", show.podcast.author)
        assertEquals("News", show.podcast.genre)
        assertEquals("News, daily.", show.description)
        assertEquals(2, show.episodes.size)
        val (newer, older) = show.episodes
        assertEquals("Newer one", newer.title)
        assertEquals("https://cdn.example.com/2.mp3", newer.audioUrl)
        assertEquals(3_725_000L, newer.durationMs)
        assertEquals("https://example.com/ep2.jpg", newer.image)
        assertEquals("Line one\nLine two \u2013 dash", newer.description)
        assertEquals("Older one", older.title) // the itunes:title doesn't double it
        assertEquals(45L * 60_000 + 30_000, older.durationMs)
        assertEquals("Plain & simple notes \u2019n stuff", older.description)
        assertEquals("The Daily Thing", older.showTitle)
        assertEquals("https://example.com/show.jpg", older.showArt)
        assertTrue(newer.publishedAt > older.publishedAt)
        assertTrue(newer.key != older.key)
    }

    @Test
    fun readsAnAtomFeed() {
        val atom = """<?xml version="1.0"?>
<feed xmlns="http://www.w3.org/2005/Atom">
  <title>Atom Show</title>
  <entry>
    <title>Episode A</title>
    <id>urn:a</id>
    <published>2026-12-01T10:00:00Z</published>
    <link rel="enclosure" href="https://cdn.example.com/a.m4a" type="audio/mp4"/>
    <summary>About A</summary>
  </entry>
</feed>"""
        val show = PodcastFeed.parse(stub, atom, KXmlParser())
        assertEquals("Atom Show", show.podcast.title)
        assertEquals(1, show.episodes.size)
        assertEquals("https://cdn.example.com/a.m4a", show.episodes[0].audioUrl)
        assertEquals("About A", show.episodes[0].description)
        assertTrue(show.episodes[0].publishedAt > 0)
    }

    @Test
    fun durationsAndDates() {
        assertEquals(90_000L, PodcastFeed.parseDuration("1:30"))
        assertEquals(3_723_000L, PodcastFeed.parseDuration("01:02:03"))
        assertEquals(61_500L, PodcastFeed.parseDuration("61.5"))
        assertEquals(0L, PodcastFeed.parseDuration("n/a"))
        assertTrue(PodcastFeed.parseDate("Tue, 1 Dec 2026 08:30:00 -0500") > 0)
        assertTrue(PodcastFeed.parseDate("2026-12-01") > 0)
    }
}
