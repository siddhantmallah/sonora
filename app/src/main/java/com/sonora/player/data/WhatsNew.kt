package com.sonora.player.data

import android.content.Context
import com.sonora.player.BuildConfig

/**
 * What changed in each Radioly release, shipped inside the app so it reads the same offline. After an update, Home
 * shows a bubble that opens the newest entry; Settings › What's new opens it any time.
 *
 * Add the new release at the top of [releases] whenever versionName is bumped.
 */
object WhatsNew {
    data class Item(val title: String, val detail: String)
    data class Release(val version: String, val date: String, val headline: String, val new: List<Item>, val fixed: List<Item>)

    /** The Play build starts its own history at its first release (the GitHub build's notes cover features it doesn't have). */
    val releases: List<Release> get() = when {
        BuildConfig.PLAY -> playReleases
        BuildConfig.SELF_UPDATE -> updaterReleases + fullReleases
        else -> fullReleases
    }

    /** Releases that only changed how Radioly updates itself: nothing new for builds a store updates. */
    private val updaterReleases: List<Release> = listOf(
        Release(
            "1.11.1", "1 Jan 2027", "Clearer updates",
            new = emptyList(),
            fixed = listOf(
                Item("When an update fails", "Radioly says what went wrong in plain words, like no internet or no space left, and what to do about it."),
                Item("Try again", "It only shows when trying again could help."),
            ),
        ),
    )

    private val playReleases: List<Release> = listOf(
        Release(
            "1.11.0", "31 Dec 2026", "Wake up to music, and arrange Home",
            new = listOf(
                Item("Music alarm", "Settings › Music alarm wakes you to your liked songs, a playlist or a station, fading in slowly. Choose the days, how long the fade takes and how loud it gets."),
                Item("Lyrics in Latin letters", "Hindi, Punjabi and other Indian lyrics can be shown the way they sound, line by line."),
                Item("Fix the timing of lyrics", "From a song's lyrics, tap Adjust timing, then Line by line, and tap Mark as each line is sung."),
                Item("Share cards", "Turn a song, an album or up to five lines of lyrics into a picture in the cover's colour, and send it anywhere."),
                Item("Arrange Home", "Settings › Arrange Home lets you drag its sections into your own order and switch off the ones you don't want."),
                Item("A sound for each headphone", "Radioly can remember the equalizer, effects and balance for each headphone and speaker. Turn it on at the bottom of the equalizer."),
                Item("Listening volume", "See how loud your week was on headphones, with a notice when it's more than is good for your ears."),
                Item("Past queues", "Started something else by mistake? The last five queues are kept behind the clock button in Up next."),
                Item("Find duplicates", "Settings › Find duplicates shows songs stored more than once and removes the extra copies."),
                Item("Quick settings tiles", "Play and Sleep timer, in the pull-down shade. Add them from Settings."),
            ),
            fixed = listOf(
                Item("Your queue", "Stations and episodes stay in it after Radioly closes."),
                Item("Songs from other apps", "A song opened from a file manager shows its title, and one from your library its lyrics too."),
                Item("Small things", "The date and weather on Home are easier to read, and the What's new bubble no longer covers them."),
            ),
        ),
        Release(
            "1.10.1", "30 Dec 2026", "New mode pages, and a crash fixed",
            new = listOf(
                Item("New pages for six modes", "Gym is a timer that fills the screen and drains as you work. Office shows when you'll finish, with your focus sessions and breaks. Party puts the cover and the next songs up large, and lets anyone add a song. Chill is only the picture. Love is the lyrics, line by line. Sleep is a dim clock and a line you drag to set when the music stops."),
                Item("Album pages in the cover's colours", "A new page for albums, coloured from the cover, with numbered songs, the length, the quality and the release details."),
                Item("Import playlists", "Library › Import playlist takes a Spotify or Apple Music link, or an M3U file, and finds the songs you have on your phone. Playlists can be saved as M3U too."),
                Item("Edit tags", "Change the title, artist, album, year and cover of a song on your phone, or of a whole album, from its menu."),
                Item("More places for lyrics", "When the first source has none, Radioly also looks in NetEase, KuGou and lyrics.ovh, and picks timed lyrics first."),
                Item("Colourful headings", "Each word gets its own colour, and now and then a wave runs through the letters. You can turn it off in Settings."),
            ),
            fixed = listOf(
                Item("Crashes", "A fault in how the app was packed could close it when a button was pressed or a screen redrew itself."),
                Item("Small things", "Status bar icons stay readable after changing theme, and the Sleep page no longer lights up with a pop-up when you set its timer."),
            ),
        ),
        Release(
            "1.10.0", "15 Dec 2026", "Mix it yourself",
            new = listOf(
                Item("DJ decks", "Turn on Settings › DJ decks, then tap Decks in Modes. Deck A is the song playing and deck B the next one, or any song from Up next. Sync matches their tempo and lines up their bars, Start drops B on the beat, and you get HI/MID/LOW with kills, a filter, tempo, Echo out and a crossfader. Slide it over to B and B carries on as the song playing."),
                Item("Smart mix learns from you", "Every mix you finish on the decks is remembered: how long it ran, how you moved the fader and when you swapped the bass. Smart mix then mixes the way you do. You can switch this off, or forget your mixes, in Settings."),
                Item("Modes", "A row on Home for what you're doing: Sky, Gym, Office, Travel, Party, Chill, Love and Sleep. A mode plays for it and turns Home over to it, with the song's cover graded like film. Travel opens Driving mode. Modes switch off after four hours."),
                Item("Smart mix reads the music", "It now finds the phrases, the key and where the next song's intro lifts, and mixes on a phrase, for about as long as you set. Beat-matched mixes hand over the bass halfway and let the old song leave through a filter. Echo out lands the new song on the old one's last beat."),
                Item("Visualizers that keep the beat", "A beat tracker drives every style, and there are four new ones: Pulse, Spectrum, Galaxy (a real spiral galaxy) and Tunnel."),
                Item("A fresh look", "Big titles across Library and Search, albums as a wall of covers, your artists' portraits in Library, Liked songs pinned at the top, artist pages with their photo and numbered top songs, recent searches as chips, and a wall of mood tiles. In the player: lyrics on the song's colour, Up next as colour strips, a Record page, a ruler seek bar, and an optional song colour look in Settings › Appearance."),
            ),
            fixed = listOf(
                Item("The island", "It grows from a round drop instead of jumping into a bar, and changes its words in place."),
                Item("Calls", "The second deck in a mix goes quiet while a call is ringing or on."),
                Item("Lossless", "The audio quality sheet now says plainly what is lossless and what isn't, and why a stream can't be made lossless."),
            ),
        ),
        Release(
            "1.9.2", "14 Dec 2026", "Covers that mix too",
            new = listOf(
                Item("Smart mix, on the cover", "As Smart mix blends into the next song, its cover opens out from the middle of the one playing, edged with a ring in its colours that moves with the beat. It fills the screen as the new song takes over."),
            ),
            fixed = listOf(
                Item("Mini player", "The progress line under the song is shorter, runs from the title to the skip button and fades out, clear of the play button."),
            ),
        ),
        Release(
            "1.9.1", "14 Dec 2026", "Plays only when you say so",
            new = emptyList(),
            fixed = listOf(
                Item("Other apps", "When a video starts in another app (an Instagram reel or story, a video on X) or another player starts, Radioly pauses and waits for you. It no longer starts again by itself when they stop. Calls and navigation prompts still hand the song back."),
                Item("Enhance and Hi-Res", "Enhance, pre-amp, balance, mono and the visualizer now work with Hi-Res output on. Before, they were silently skipped on every song. Playback speed and pitch work with it too."),
                Item("Lossless and Hi-Res badges", "They stay when one song flows into the next (ALAC files lost theirs), and FLAC files with a tag in front show their bit depth."),
                Item("Driving mode", "Voice, Always-On and the location buttons no longer shrink Radioly into the floating map window, auto-start doesn't reopen Driving mode after you leave it, the speed limit no longer flickers off, and GPS and lookups stop when you leave Radioly."),
            ),
        ),
        Release(
            "1.9.0", "10 Dec 2026", "Like your artists, and mixes like a DJ",
            new = listOf(
                Item("Like an artist", "A heart on every artist page. The artists you like get their own row on Home and in Library, and show up more in your mixes."),
                Item("Smart mix, rebuilt", "Radioly now listens to the end of one song and the start of the next before it mixes them. When the beats fit, the next song is matched to the tempo and dropped in on the bar, with the bass handed over and the old song filtered away. A fade-out gets a long, smooth blend; two songs that don't fit get a quick, clean cut. Silence at either end is skipped."),
            ),
            fixed = emptyList(),
        ),
        Release(
            "1.8.0", "7 Dec 2026", "Radioly in your car, on your fold, and sideways",
            new = listOf(
                Item("Android Auto", "Browse For you, Recent, your Library and Radio on the car's screen, with artwork, and ask for a song, artist or station by voice."),
                Item("Foldables and big screens", "A navigation rail on wide screens, the player beside its lyrics or queue when the phone is open, and tabletop mode when it's half folded."),
                Item("Daily Mixes from your music", "Mixes made from the songs on your phone, grouped by what's played together, genre and era, from the very first day, and endless autoplay that keeps going with songs that fit."),
                Item("Smarter lyrics", "Lyrics are found for more songs, even with messy titles, and the lyric line holds through a slow song's pauses."),
                Item("Pauses for other apps", "When a video or another app starts playing, Radioly pauses, and picks the song up again a couple of seconds after it stops."),
                Item("Sideways", "Driving mode and Always-On keep the map on screen when the phone is sideways, and Home, Search and Library use the width."),
            ),
            fixed = listOf(
                Item("Mini player and Home", "The mini player glows and floats with the music, radio stations without a logo get a cover of their own, and Radioly opens faster."),
            ),
        ),
        Release(
            "1.7.0", "2 Dec 2026", "Welcome to Radioly",
            new = listOf(
                Item("Live radio", "Tens of thousands of stations from around the world: by mood, genre or country, with your favourites and recent stations a tap away. Home finds radio for the time of day."),
                Item("A sky that's really outside", "Home follows the sun, clouds and rain where you are. Sky Mix tunes in to the weather."),
                Item("Your music, beautifully", "Synced lyrics, neon visualizers, Smart mix, Radioly Enhance, Driving mode, casting and your yearly Recap."),
            ),
            fixed = emptyList(),
        ),
    )

    private val fullReleases: List<Release> = listOf(
        Release(
            "1.11.0", "31 Dec 2026", "Wake up to music, and SoundCloud",
            new = listOf(
                Item("Music alarm", "Settings › Music alarm wakes you to your liked songs, a playlist or a station, fading in slowly. Choose the days, how long the fade takes and how loud it gets."),
                Item("SoundCloud", "Search has a SoundCloud tab, and its songs play like any other. They can't be downloaded or cast, and some are only 30-second previews."),
                Item("New from your artists", "Albums and singles from the last two months by the artists you've hearted, on Home."),
                Item("Lyrics in Latin letters", "Hindi, Punjabi and other Indian lyrics can be shown the way they sound, line by line."),
                Item("Fix the timing of lyrics", "From a song's lyrics, tap Adjust timing, then Line by line, and tap Mark as each line is sung."),
                Item("Share cards", "Turn a song, an album or up to five lines of lyrics into a picture in the cover's colour, and send it anywhere."),
                Item("Arrange Home", "Settings › Arrange Home lets you drag its sections into your own order and switch off the ones you don't want."),
                Item("A sound for each headphone", "Radioly can remember the equalizer, effects and balance for each headphone and speaker. Turn it on at the bottom of the equalizer."),
                Item("Listening volume", "See how loud your week was on headphones, with a notice when it's more than is good for your ears."),
                Item("Past queues", "Started something else by mistake? The last five queues are kept behind the clock button in Up next."),
                Item("Find duplicates", "Settings › Find duplicates shows songs stored more than once and removes the extra copies."),
                Item("Quick settings tiles", "Play and Sleep timer, in the pull-down shade. Add them from Settings."),
                Item("Android TV", "Radioly now also opens on Android TV and Google TV, with a home, search and player made for the remote. This is its first version."),
            ),
            fixed = listOf(
                Item("Your queue", "Stations, episodes and online songs stay in it after Radioly closes."),
                Item("Songs from other apps", "A song opened from a file manager shows its title, and one from your library its lyrics too."),
                Item("Small things", "The date and weather on Home are easier to read, and the What's new bubble no longer covers them."),
            ),
        ),
        Release(
            "1.10.1", "30 Dec 2026", "New mode pages, and a crash fixed",
            new = listOf(
                Item("New pages for six modes", "Gym is a timer that fills the screen and drains as you work. Office shows when you'll finish, with your focus sessions and breaks. Party puts the cover and the next songs up large, and lets anyone add a song. Chill is only the picture. Love is the lyrics, line by line. Sleep is a dim clock and a line you drag to set when the music stops."),
                Item("Album pages in the cover's colours", "A new page for albums and online playlists, coloured from the cover, with numbered songs, the length, the quality and the release details."),
                Item("Import playlists", "Library › Import playlist takes a Spotify, Apple Music or YouTube Music link, or an M3U file. Songs that can't be found are listed. Playlists of songs on your phone can be saved as M3U too."),
                Item("Edit tags", "Change the title, artist, album, year and cover of a song on your phone, or of a whole album, from its menu."),
                Item("More places for lyrics", "When the first source has none, Radioly also looks in NetEase, KuGou and lyrics.ovh, and picks timed lyrics first."),
                Item("Download buttons and new charts", "Download a song straight from its row or from the player. Home also shows what's on top on Apple Music and Spotify."),
                Item("Colourful headings", "Each word gets its own colour, and now and then a wave runs through the letters. You can turn it off in Settings."),
                Item("Your name on Home", "The big greeting now says hello to you when you're signed in."),
            ),
            fixed = listOf(
                Item("Crashes", "A fault in how the app was packed could close it when a button was pressed or a screen redrew itself."),
                Item("Downloads", "They run at full speed, and ones that fail can be tried again from the Downloads page."),
                Item("Small things", "Status bar icons stay readable after changing theme, music video covers lose their black bars, and the DJ card on Home is easier to read."),
            ),
        ),
        Release(
            "1.10.0", "15 Dec 2026", "Mix it yourself",
            new = listOf(
                Item("DJ decks", "Turn on Settings › DJ decks, then tap Decks in Modes. Deck A is the song playing and deck B the next one, or any song from Up next. Sync matches their tempo and lines up their bars, Start drops B on the beat, and you get HI/MID/LOW with kills, a filter, tempo, Echo out and a crossfader. Slide it over to B and B carries on as the song playing."),
                Item("Smart mix learns from you", "Every mix you finish on the decks is remembered: how long it ran, how you moved the fader and when you swapped the bass. Smart mix then mixes the way you do. You can switch this off, or forget your mixes, in Settings."),
                Item("Modes", "A row on Home for what you're doing: Sky, Gym, Office, Travel, Party, Chill, Love and Sleep. A mode plays for it and turns Home over to it, with the song's cover graded like film. Travel opens Driving mode. Modes switch off after four hours."),
                Item("Smart mix reads the music", "It now finds the phrases, the key and where the next song's intro lifts, and mixes on a phrase, for about as long as you set. Beat-matched mixes hand over the bass halfway and let the old song leave through a filter. Echo out lands the new song on the old one's last beat."),
                Item("Visualizers that keep the beat", "A beat tracker drives every style, and there are four new ones: Pulse, Spectrum, Galaxy (a real spiral galaxy) and Tunnel."),
                Item("A fresh look", "Big titles across Library and Search, albums as a wall of covers, your artists' portraits in Library, Liked songs pinned at the top, artist pages with their photo and numbered top songs, recent searches as chips, and a wall of mood tiles. In the player: lyrics on the song's colour, Up next as colour strips, a Record page, a ruler seek bar, and an optional song colour look in Settings › Appearance."),
                Item("Song languages", "Choose the languages you listen in (Settings › Song languages). Automatic includes English, so suggestions are no longer only Indian songs."),
                Item("Your artists", "One row on Home with the artists you've hearted and the ones you play most. Open it as a deck of cards that plays a muted music video of each one. Artists you only stream open their YouTube Music page."),
                Item("Autoplay that listens", "Autoplay follows the songs you let play this session, leaves skipped ones out, and swaps its picks after two skips in a row."),
            ),
            fixed = listOf(
                Item("The island", "It grows from a round drop instead of jumping into a bar, and changes its words in place."),
                Item("Calls", "The second deck in a mix goes quiet while a call is ringing or on."),
                Item("Lossless", "The audio quality sheet now says plainly what is lossless and what isn't, and why a stream can't be made lossless."),
            ),
        ),
        Release(
            "1.9.2", "14 Dec 2026", "Covers that mix too",
            new = listOf(
                Item("Smart mix, on the cover", "As Smart mix blends into the next song, its cover opens out from the middle of the one playing, edged with a ring in its colours that moves with the beat. It fills the screen as the new song takes over."),
            ),
            fixed = listOf(
                Item("Mini player", "The progress line under the song is shorter, runs from the title to the skip button and fades out, clear of the play button."),
            ),
        ),
        Release(
            "1.9.1", "14 Dec 2026", "Plays only when you say so",
            new = emptyList(),
            fixed = listOf(
                Item("Other apps", "When a YouTube video, an Instagram reel or story, a video on X or another player starts, Radioly pauses and waits for you. It no longer starts again by itself when they stop. Calls and navigation prompts still hand the song back."),
                Item("Enhance and Hi-Res", "Enhance, pre-amp, balance, mono and the visualizer now work with Hi-Res output on. Before, they were silently skipped on every song. Playback speed and pitch work with it too."),
                Item("Lossless and Hi-Res badges", "They stay when one song flows into the next (ALAC files lost theirs), and FLAC files with a tag in front show their bit depth."),
                Item("Driving mode", "Voice, Always-On and the location buttons no longer shrink Radioly into the floating map window, auto-start doesn't reopen Driving mode after you leave it, the speed limit no longer flickers off, and GPS and lookups stop when you leave Radioly."),
            ),
        ),
        Release(
            "1.9.0", "10 Dec 2026", "Like your artists, and mixes like a DJ",
            new = listOf(
                Item("Like an artist", "A heart on every artist page, from search or your library. The artists you like get their own row on Home and in Library, and show up more in your mixes and recommendations."),
                Item("Smart mix, rebuilt", "Radioly now listens to the end of one song and the start of the next before it mixes them. When the beats fit, the next song is matched to the tempo and dropped in on the bar, kick on kick, with the bass handed over and the old song filtered away. A fade-out gets a long, smooth blend; two songs that don't fit get a quick, clean cut. Silence at either end is skipped and the two are evened out in loudness."),
            ),
            fixed = emptyList(),
        ),
        Release(
            "1.8.0", "7 Dec 2026", "Radioly in your car, on your fold, and sideways",
            new = listOf(
                Item("Android Auto", "Browse For you, Recent, your Library and Radio on the car's screen, with artwork, and ask for a song, artist or station by voice."),
                Item("Foldables and big screens", "A navigation rail on wide screens, the player beside its lyrics or queue when the phone is open, and tabletop mode when it's half folded."),
                Item("Smarter lyrics", "Lyrics are found for more songs, even with messy titles, and YouTube Music's lyrics fill in when nothing else has them. On slow songs the lyric line holds through the pauses."),
                Item("Recommendations that listen", "Radioly notices how much of a song you hear: an early skip counts as a no, songs on repeat rank up, and artists you play at this time of day come first. Daily Mixes from your first day, never the same song in two mixes, and endless autoplay for the songs on your phone."),
                Item("Library with no music on the phone", "Songs, Albums, Artists and Genres show YouTube Music instead: your liked songs, albums and artists when you're signed in, the charts and new releases when you're not."),
                Item("Pauses for other apps", "When a video or another app starts playing, Radioly pauses, and picks the song up again a couple of seconds after it stops."),
                Item("A mini player that moves with the music", "The song's colours glow out of the play button with the beat, the button floats while music plays, and the progress line is a wave in the artwork's colours."),
                Item("Sideways", "Driving mode and Always-On keep the map on screen when the phone is sideways, and Home, Search and Library use the width instead of being squeezed."),
            ),
            fixed = listOf(
                Item("Home", "Recently played sits right after Top picks, radio stations without a logo get a cover of their own, and the sky leaves more room for music."),
                Item("Player", "Up next glows with the beat instead of being cut off, and the Recap button on Home is no longer clipped."),
                Item("Faster start", "Radioly opens faster: the app now ships a startup profile."),
            ),
        ),
        Release(
            "1.7.4", "3 Dec 2026", "A cleaner stage for radio",
            new = emptyList(),
            fixed = listOf(
                Item("Visualizer on radio", "The visualizer now plays on a clean, dark stage for radio stations. The station's logo tile no longer shows through behind it as a grey square."),
            ),
        ),
        Release(
            "1.7.3", "3 Dec 2026", "Radioly's new address",
            new = emptyList(),
            fixed = listOf(
                Item("Links to radioly.in", "Radioly's website is radioly.in. The privacy policy in Settings opens there now, and radio stations see that address when Radioly connects."),
            ),
        ),
        Release(
            "1.7.2", "3 Dec 2026", "Radioly is open source",
            new = listOf(
                Item("Free software", "Radioly's code is now under the GNU GPL v3: anyone can read it, check what the app does and build it themselves. It's on GitHub."),
                Item("Ready for F-Droid", "There's now a version of Radioly built only from free software, for F-Droid. It has everything here except Google Cast, which needs Google Play services; casting to DLNA TVs and speakers works there too."),
            ),
            fixed = emptyList(),
        ),
        Release(
            "1.7.1", "2 Dec 2026", "Station logos, done right",
            new = emptyList(),
            fixed = listOf(
                Item("Radio logos", "A station's logo now sits whole on a light tile in the player, instead of being blown up into a blurry, cropped smear. Stations without a logo show a radio icon."),
            ),
        ),
        Release(
            "1.7.0", "2 Dec 2026", "Sonora is now Radioly",
            new = listOf(
                Item("A new name", "Sonora is now Radioly. Same app, same music, same settings: your library, likes, playlists, downloads and history all stay just as they were."),
                Item("Live radio", "Tens of thousands of stations from around the world, by mood, genre or country. Find it in Library and Search, and Home has radio for the time of day."),
                Item("radioly.in", "Radioly has a home on the web at radioly.in, with every release and what's new."),
            ),
            fixed = emptyList(),
        ),
        Release(
            "1.6.6", "1 Dec 2026", "Your 2026 Recap, wave to play, and an app that knows the moment",
            new = listOf(
                Item("Your yearly Recap", "All December, Home has your 2026 in music: top songs, artists and albums, your on-repeat day, your week, a song for every season, where your music came from and your listener type, from Radioly and your YouTube Music history. Tap “Play with sound” and each story plays its own song; share any story, or the summary card, as an image."),
                Item("Wave to control", "Wave a hand over the top of the phone to skip, hold it there to pause or play. A drop of liquid reaches out of the screen right under the sensor (the top, or the side in landscape) to answer your hand. In the Recap a wave turns the story. Turn it off in Settings › Appearance."),
                Item("Context everywhere", "Home shows what Radioly noticed (the time, the weather, your headphones, the connection). Search suggests searches for right now, and Library, Liked songs and Downloads each get a card for this moment, like your evening songs or what plays offline."),
                Item("A livelier sky", "Weather, air quality and Sky Mix are lit liquid glass: the weather is a little moving picture, the air quality a filling gauge, the heart beats and the car drives."),
                Item("New Library cards", "Liked songs, Downloads, Your Replay and New playlist are bright cards of liquid colour with moving icons and what's inside."),
            ),
            fixed = listOf(
                Item("Recap music", "Closing the Recap stops the music it played (unless you chose “Play your top songs”)."),
                Item("Saving", "If your phone's storage is full, liking a song or editing a playlist tells you instead of failing silently."),
            ),
        ),
        Release(
            "1.6.5", "1 Dec 2026", "Smoother, lighter, and fixes for Fluid",
            new = listOf(
                Item("Smoother everywhere", "Changing songs no longer makes the whole app redraw: the colours switch once the swipe has settled, and the tab drop flows into the new colour on its own."),
            ),
            fixed = listOf(
                Item("Battery", "Nothing you can't see keeps moving: the sky, Top picks, the Right now card and the playing bars rest on other tabs, and the hidden player stops its seek bar, title and video lookups."),
                Item("Back button", "With the player open, Back closes the player first, then the queue or Search, then goes Home."),
                Item("Swiping songs", "Works with the same song twice in a row, wraps round with repeat on, and never skips the wrong way."),
                Item("Search", "The keyboard closes when you swipe away, and mood tiles load only when you open Search."),
                Item("Covers", "Always fly from the card you tapped, and the player grows from the right spot in landscape."),
                Item("Right now", "No more cards for untagged songs, and your habits follow your own time zone."),
                Item("Readability", "Blue and violet accents are lighter in dark mode."),
                Item("Shortcuts", "Opening Radioly from a launcher shortcut no longer crashes on a cold start."),
            ),
        ),
        Release(
            "1.6.4", "1 Dec 2026", "Fluid: an app that moves like liquid",
            new = listOf(
                Item("The player grows out of the dock", "Drag the mini player up and its glass grows into the full player under your finger, the little cover flying up and swelling into the big one. Drag down and it all flows back into the dock."),
                Item("Songs are a deck", "Swipe the mini player, or the song title in the player, and the song slides with your finger while the next one slides in beside it. Let go and it plays; at either end of the queue it gives like rubber."),
                Item("Swipe between tabs", "Home, Search and Library sit side by side: swipe across and the pages follow your finger, sliding like cards, with the tab drop flowing along under it."),
                Item("Covers that fly", "Tap an album, playlist or artist and its cover flies out of the card into the page; go back and it flies home."),
                Item("Right now", "Home writes a few cards for this moment: pick up what you paused (first in line when your headphones connect), the artist you play around this hour, one you've been missing, new songs on your phone, rain, mornings and late nights. Tap a small one and it pours up into the big card."),
                Item("The liquid island", "A drop at the top swells to tell you what just happened: headphones in or out (with Resume), offline and back, the sleep timer, finished downloads. Then it draws back in."),
                Item("Colours that follow the music", "The whole app slowly takes on the colours of the song that's playing: the tab, switches and rings. Turn it off in Settings › Appearance."),
                Item("Glass that breathes", "While music plays, the play buttons swell and their rings glow with the beat. It settles when you pause."),
                Item("Pages pour in", "Open an album, artist, playlist or a setting and the page spreads out from where you tapped, like a drop."),
                Item("Lists that flow", "Rows rise into place as they arrive, stretch a little when you fling, and spring back together. Cards give under your finger."),
                Item("Pull to refresh, as a drop", "Pull Home down and a drop draws out of the top edge, snaps free with a tick and spins while it refreshes."),
            ),
            fixed = emptyList(),
        ),
        Release(
            "1.6.3", "1 Dec 2026", "Sharper video artwork, and a round of fixes",
            new = listOf(
                Item("Video artwork picks better", "It only shows a song's own official video: no lyric videos, and no other song by the same artist when this one has none."),
            ),
            fixed = listOf(
                Item("Video artwork", "Shows up after a quick skip, picks up again after you seek to the end and back, and never mixes Wi-Fi and mobile-data copies."),
                Item("Battery", "The seek bar, lyrics and the rings in the dock stop updating while Radioly is in the background."),
                Item("Top picks", "A card only becomes your play/pause when you actually started that mix."),
                Item("Casting", "A song you add while casting stays in your queue when you stop, a queue changed on a TV comes back right, and the heart doesn't flip back."),
                Item("Location", "Closing the permission dialog the first time no longer sends you to Android's settings."),
                Item("Your data", "Song details and likes can't be lost at startup, backups no longer try to include downloaded songs, and the play queue isn't restored onto another phone."),
                Item("Updates", "An update that can't ask you to confirm now says so, instead of staying on Installing."),
            ),
        ),
        Release(
            "1.6.2", "1 Dec 2026", "Video artwork, and cut-outs that tell you things",
            new = listOf(
                Item("Video artwork", "The song's official music video plays silently in place of its cover, in step with the song. Pause and the cover comes back. It's on for Wi-Fi; turn it on for mobile data in Settings."),
                Item("Cut-outs that mean something", "The ring around play/pause fills as the song plays. The queue button's ring counts down to the next song, with the time beside Up next. A paused cut-out settles in closer."),
                Item("Top picks you can pause", "While a mix from Top picks is playing, its button pauses and resumes it, and the ring shows how far through the mix you are."),
                Item("Playing here", "Library's Songs card says so while a song from your phone is playing."),
            ),
            fixed = listOf(
                Item("Crashes", "No more crashes on lyrics with a double space, importing a damaged history file, tapping an artist with no name, or editing the queue while casting to a TV."),
                Item("Casting", "Songs you add while casting now reach your Chromecast or Google TV. Swiping Radioly away no longer stops casting, and the sleep timer pauses the TV."),
                Item("Updates", "A download no longer gets stuck at 100% if you leave Settings, and you get a notification to confirm when Radioly is in the background."),
                Item("Liked songs", "A dropped connection no longer takes hearts off your songs, and signing out clears your YouTube likes."),
                Item("Playback", "The sleep timer's fade always restores the volume, end-of-track sleep works with mixing, and repeat-all no longer loops forever when nothing can play."),
                Item("Lists and search", "Long playlists keep loading as you scroll, and a quick change of search filter no longer shows an error."),
                Item("Driving mode", "Back closes Where to?, an ended route stays ended, and location requests no longer dead-end."),
                Item("TalkBack", "You can now seek, set the volume and use every slider, including the equalizer."),
            ),
        ),
        Release(
            "1.6.1", "30 Nov 2026", "Updates that install themselves",
            new = listOf(
                Item("Quiet updates", "From the next update on, tapping Download and install is all it takes: the update installs in the background without Android's confirm screen, and a notification tells you when the new version is ready."),
            ),
            fixed = emptyList(),
        ),
        Release(
            "1.6.0", "30 Nov 2026", "Liquid all the way down",
            new = listOf(
                Item("The compact dock flows too", "Scroll down and the slim dock's song pill ends in a round cradle, with play/pause sitting in it, half in and half out. Press it and the cradle closes in around it, then wobbles back."),
            ),
            fixed = emptyList(),
        ),
        Release(
            "1.5.9", "30 Nov 2026", "A liquid look, and a note after every update",
            new = listOf(
                Item("What's new, after every update", "When Radioly updates, a bubble flows out on Home. Tap it to see what's new and what's fixed, like this. It's in Settings too."),
                Item("A liquid look", "Cards are poured around soft cut-outs where their buttons sit: play/pause in the mini player, the queue in the player, play on Top picks, and the labels on Library. Press one and the cut-out closes in around it, then wobbles back."),
                Item("A search bar that flows", "Start typing and a round search button splits off the bar like a drop."),
                Item("Smoother pages", "Pages slide in on springs, and tabs rise softly into place."),
                Item("Shuffle from the queue", "The second button in the queue now turns shuffle on and off."),
                Item("Clearer Playing on", "It shows the song's format and how it reaches your device, and the TV or speaker while you're casting."),
            ),
            fixed = listOf(
                Item("Sleep timer", "+10 min adds exactly ten minutes, and the dial shows the right time left when you open it again."),
                Item("Volume bar", "The percentage matches your phone after a drag, the text stays readable at every level, and TalkBack can use it."),
                Item("Always-On screen", "No longer crashes on Android 8.0."),
                Item("Replay", "Sharing your card no longer crashes, and each song shows its own play count."),
                Item("Artists and albums", "One that isn't on your phone opens a page with a way back, not a blank screen."),
                Item("Equalizer", "No longer crashes on phones that have no EQ bands."),
                Item("Lyrics search", "Shows the results of your latest search, not an older one."),
                Item("Home", "The sky's colour no longer jumps as you scroll."),
                Item("TalkBack", "Reads the sleep timer lengths, the sky buttons and Audio details properly."),
            ),
        ),
        Release(
            "1.5.8", "30 Nov 2026", "A tidier Playing on",
            new = emptyList(),
            fixed = listOf(Item("Playing on", "Tidier spacing in the line under your device's name.")),
        ),
        Release(
            "1.5.7", "30 Nov 2026", "Smooth clouds and new glass sheets",
            new = listOf(
                Item("A new Sleep timer", "A glass dial with a ring of light that runs down, one slider for the length, and +10 min or Turn off while it runs."),
                Item("A new Playing on sheet", "Your device big in the middle with its codec, a thick glass volume bar and a clean list of outputs."),
                Item("A cleaner Home", "Liked songs and Driving mode are round glass buttons beside Sky Mix."),
                Item("Smarter autoplay", "Never queues a second version of a song that's already in your queue."),
            ),
            fixed = listOf(
                Item("Clouds", "No more blocky steps and streaks, however long the app stays open."),
                Item("Back button", "Closes the player first."),
                Item("Artwork", "Covers that failed offline come back when you reconnect."),
                Item("Driving mode", "Starts fresh each time, and Where to? understands more Google Maps links."),
            ),
        ),
        Release(
            "1.5.6", "30 Nov 2026", "Works offline",
            new = listOf(
                Item("Offline mode", "With no internet, Home shows what you can still play: downloads, your phone's music, and one tap to shuffle it all."),
                Item("Cancel downloads anywhere", "From song and player menus, the Downloads page, Cancel all, or the notification."),
                Item("Buttons you can feel", "Play, pause, next and previous shrink, ripple and tick when you tap them."),
            ),
            fixed = listOf(
                Item("Downloads", "Tell you what's happening: started, already saved, finished or failed."),
                Item("Artwork offline", "Covers of downloaded songs are saved with them."),
            ),
        ),
        Release(
            "1.5.5", "30 Nov 2026", "A new icon: the Sonic sun",
            new = listOf(
                Item("The Sonic sun", "A setting sun made of equalizer bars over a dusk horizon."),
                Item("Themed icons", "Keeps its shape in your wallpaper's colours."),
            ),
            fixed = emptyList(),
        ),
    )

    /** This build's notes (or the newest, if this build has none). */
    val current: Release get() = releases.firstOrNull { it.version == BuildConfig.VERSION_NAME } ?: releases.first()

    private fun prefs(c: Context) = c.getSharedPreferences("whats_new", Context.MODE_PRIVATE)

    /**
     * True the first time Radioly opens after an update (not after a fresh install, which has nothing "new" to show).
     */
    fun justUpdated(c: Context): Boolean {
        val seen = prefs(c).getInt("seen_code", 0)
        if (seen >= BuildConfig.VERSION_CODE) return false
        // Nothing to tell about this version in this build: don't announce the last one again.
        if (releases.none { it.version == BuildConfig.VERSION_NAME }) { markSeen(c); return false }
        if (seen == 0) {
            // No record yet: either a fresh install, or an update from a version before this feature.
            val info = runCatching { c.packageManager.getPackageInfo(c.packageName, 0) }.getOrNull()
            if (info == null || info.firstInstallTime == info.lastUpdateTime) { markSeen(c); return false }
        }
        return true
    }

    fun markSeen(c: Context) { prefs(c).edit().putInt("seen_code", BuildConfig.VERSION_CODE).apply() }
}
