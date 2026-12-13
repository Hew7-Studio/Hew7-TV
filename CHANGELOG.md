# Hew7 TV changelog

## 2.0.183 — 1 December 2026

From here on, every build is numbered 2.0.<commits>, on Android and Windows alike, so a version
always names one exact build.

**Portals work like a MAG box.** One portal session kept alive the way a MAG box keeps it; films and
series load page by page as you browse, and empty categories are dropped. Series stay in Video Club
where the portal puts them, with a Series pill only when the portal has its own Series section. A
Radio pill, a TV Archive pill (channels that keep an archive, the days they go back, each day's
programmes, grouped by category), and a Portal page in Settings with the plan, account, expiry and
device. Provider messages show once, as plain text. Smart Auto picks the best version of a title.

**Radio gets a record player.** A station plays on a spinning record with its logo as the label; the
record stops when paused. On Windows the station's song titles show as they change. Portal radio plays
its own address, and the device's MAC goes only to the portal.

**New film and series pages.** One layout for both: a tinted backdrop, quality and genre badges, Play
or Resume, Watch Later, a download button and a ⋯ menu. Films get More Like This from the same
category, and Mark as Watched, Play from Start and Remove from Continue Watching in ⋯. Series get a
Play button for the next unwatched episode, a season row with a sort control (Oldest or Newest first),
episode pictures, and Mark Season as Watched / Not Watched. Scrolling down into the episodes or More
Like This folds the header to its title and buttons, so more fits on screen.

**Know what you've watched.** Films and episodes watched to the end are remembered, per provider, and
included in backups. Film posters show where a started film was left in every category (with the
minutes left when in focus), a ✓ when watched, and a NEW tag for titles added in the last week.

**Watch Later, Skip Intro and Next Episode.** Watch Later on film and series pages, with its own row
on Home. Skip Intro learns where an intro ends from your own skips; Next Episode appears near the end.

**Your own channel lists.** Hold OK on a channel (or Menu, a long press, a right-click) to favourite it,
put it in one of up to 20 lists of your own, reorder Favourites or a list, or hide just that channel.

**More in the player.** Live pause and rewind; catch-up from the TV guide; Playback Speed and a Sleep
Timer; Audio Sync and Subtitle Sync; Subtitle Appearance with a live preview; compact format badges and
Stats for Nerds; network shown as a small car (green, amber, red). A channel the server stops sending
is reopened by itself, up to 3 times. Dolby TrueHD now plays with sound, MP1/MP2/MP3 sound is decoded,
and stuck HLS channels recover. Settings → Start Screen opens on Home, Live TV or the last channel.

**Recording, downloads and two channels at once.** Record a channel (now, or your own start and end),
download films and whole seasons, and watch two channels side by side, within your provider's stream
limit, on Android and Windows. Recordings & Downloads sit behind the parental PIN.

**Private spaces and the Adult section.** Providers, groups and channels can be hidden and locked behind
a 6-digit code typed in Search, with their own PIN. Adult content is hidden everywhere until its code is
typed in Search and its own PIN is entered; it has its own pill and home, and locks when left untouched
or when you leave the app. It never appears on Home, in Search, or in what other apps can see.

**Other apps can see what's on.** While a channel, film or episode plays, Hew7 TV shares its title, the
channel and the logo (or the channel's initials tile when the provider gives no logo) with the system's
media controls and with launchers such as the Hew7 launcher. Live channels show no progress bar. Adult,
locked and private viewing shares only "Hew7 TV"; no address, list or history is ever shared, and other
apps can only play, pause or stop.

**Phones and Windows.** Phones get picture-in-picture, edge swipes left to the system, and a swipe up that
shrinks video into the floating window. On Windows: a title bar in the app's own colours with a search
box, Windows Snap, full screen with the taskbar on hover, one Hew7 TV at a time, subtitles drawn as on
the TV, and the TV's side panels. Voice search on devices that have voice input.

**Also:** 11 new languages (Spanish, Portuguese (Brazil), French, German, Italian, Arabic, Turkish,
Russian, Polish, Dutch and Hindi); encrypted backup and restore; pick an .m3u file from the device
instead of a link; categories organise themselves (shared prefixes, tags and short codes); Live TV and
film lists keep your place when you come back; the phone's QR sign-in page carries Hew7 TV's branding,
works in light and dark, and ends on a thank-you page; text boxes are solid while selected (no more box
showing through the glass); "database is locked" is fixed.

**Security:** code-shaped searches never reach the provider; titles a portal marks as censored stay out
of Search; no reconnecting while the app is hidden; the home-network block checks real addresses; the
PIN lockout can't be cut short by changing the clock; the app's preview in Android's recent apps is
blank.

## 2.0.0 — 15 November 2026

**Hew7's glass.** Every screen takes on the Hew7 launcher's glass: panels are a see-through tint over
the background design (smoky in the dark theme, frosted in the light one) with a fine light rim, a
highlight along the top edge and, on the main cards and panels, a soft glow in the signature violet.
Panels that open over other content (Settings, Search, dialogs) and the player's bar use a stronger
glass, so what's behind never clutters them. There's no blur: Android 11 TVs can't, and it would
cost budget TVs frames; the glass draws as cheaply as the solid panels did.

**More streams play.** Channels and films whose address doesn't say what the stream is (no ".m3u8",
such as ".../live/123") are recognised as HLS or DASH by themselves.

**YouTube channels play inside Hew7 TV**, in YouTube's official embedded player, with Hew7 TV's own
controls (channel up and down, play/pause, lock, the info bar); the picture makes room for them, as
YouTube allows nothing drawn over its player. If a channel's owner doesn't allow embedding, "Watch on
YouTube" opens the YouTube app.

**Clearer "can't play" messages**, with a short technical reason (never the address); phones say
"phone". The live info bar stays up while paused (a tap, or Up, hides it to see the paused picture).

**Also:** a faster first start after the TV is switched on (the daily list refresh no longer holds up
Home); finger scrolling on phones' Settings and setup pages; the phone's QR sign-in takes a Package
and no longer drops while you type; Continue Watching titles can be removed.

## 1.0.0 — 29 October 2026

The first release. The development builds listed further down (numbered 1.0.0 to 1.2.0 at the time,
before anything was released) are all part of it.

**Motion, built for budget TVs.** An opening animation the first time the app starts after being
closed: Hew7 TV's sunrise draws in on its icon, which then glides into the top bar while the screen
rises behind it. Sections slide in from the direction you're heading; Search, Settings and player
Options slide in from the right; the player's info card slides up. Focus is shown by lift (a small
grow and a soft shadow), never an outline. Settings → Animations (or Android's "Remove animations")
turns it all off. Measured on a 32-bit TCL: the opening and the Live TV tiles run at 10–17 ms a frame.

**Home, reworked.** A big card for what you were watching (Resume), or the newest film when there's
nothing to resume; beside it, what's on now on your favourite channels. Then Continue watching, Recently
added movies and series (newest first, by the date the provider added them), and favourite channels. No
more of the same channel three times over. ▲ from either card goes to the Home pill; from the first row,
▲ goes to the card above it, and ▼ from the On now card lands on the poster under its middle. Home now
shows straight away when you come back to it (it used to read the whole catalogue each time).

**Easy to see what's selected.** Every poster has its title underneath; the one in focus lifts well clear
of the rest, its title turns bold and scrolls when it's long, in a dark pill like every other focused button.
Shadows and lifted posters are no longer cut off at the edge of a row.

**Movies and Series, simpler to move around.** A card about the category you're on (its name, how many
titles, how many arrived this week, its newest posters) and the categories as chips stay in place; only the posters scroll, one row at a time with a short even slide, the row in
focus always at the top. Big categories such as All show their newest posters at once and read the rest
in the background. OK on a poster opens its page (Play, Resume, episodes). ▼ from
the pill goes to the chosen category, ▼ again to the posters; ▲ and Back return the same way.

**Watch grows into the player.** In Live TV, Watch grows the preview tile (the channel's logo) to fill
the screen, and the player takes over from there.

**Network line in the player.** The info card shows how fast the video arrives, how fast it needs to,
and how far ahead the player has it; when the provider sends slower than the video plays and the
buffer runs low, it says so.

**Stalker portals (MAC address).** A fourth way to set up, beside Login, Playlist link and Package: the
portal address and the MAC address your provider registered (or "Make one for me", which makes one in
the MAG range to send to your provider). Live channels, films and series load from the portal, and each
plays through a fresh link the portal makes at that moment. The MAC works like a password: it is kept
encrypted with your other logins and never saved with the lists. Very large portals load their newest
films and series first (about 20,000 titles). Portals have no TV guide of their own.

**Sign in with your phone.** The setup screen shows a QR code beside the form: scan it with a phone on
the same Wi-Fi, fill in your login, playlist link or portal there, and the details appear on the TV, ready for
Connect. The TV serves that one form itself, only on your home network, at a one-off address that works once and for five minutes (a fresh one replaces
it), only while the setup screen is open; nothing goes through the internet or any other server.

**Theme: Automatic.** Settings → Theme is now a page: Automatic (light from sunrise to sunset, dark at
night, the new default), Light, Dark, and Match Hew7 when the Hew7 launcher is installed. Automatic works
out the times on the TV from its time zone's main city (the tz database's public-domain table is
bundled): no location permission, nothing looked up. A choice made before is kept.

**Backgrounds.** Soft abstract backgrounds behind every screen, gentler on the eyes than a plain one:
Dawn, Lagoon, Meadow, Dusk and Stone, each with a light and a dark version that follows the theme, or
Plain as before. Settings → Background: pick one, or Automatic, which moves through them every hour,
every 3 hours or every day. Each is drawn once into a small picture that every screen shares, so it
costs a budget TV no more than the plain colour did.

**Living tiles.** Live TV's groups, channels and preview make room for whichever you're in (groups
shrink to initials beside the preview); Home's two cards share their width; while typing in setup,
the heading folds away and the privacy card shrinks to a lock.

**Look.** A softer palette for less glare: warm paper instead of white, the logo's violet as the
signature colour, coral for LIVE. The top bar shows Hew7 TV's own icon. The time sits in the top-right
corner of every screen, and in the player with its info card.

**Typing on a TV.** Moving onto a field only highlights it; OK opens the keyboard; Done, OK or Back
closes it. The playlist link is shown as you type; the password is hidden, and an eye button beside
either shows or hides it. Stray spaces from the TV keyboard no longer break an address.

**Moving with the remote.** Each section opens with its pill in the top bar highlighted; ◀ ▶ move
along the pills and ▼ goes in. Inside a section the arrows stay inside it, and ▲ from the top returns
to that section's pill. Search, Reload and Settings are reached only along the pills (▶ past Series)
and lead back the same way. Back walks out a step at a time: from the player to the channel list, to the groups (and out
of opened categories), to the section's pill, then Home. On Home, Back asks first: "Leave Hew7 TV?" with
Stay in focus; a second Back leaves, and the question goes away by itself after a few seconds.

**Live TV as tiles.** Groups, channels and the preview are three cards; the one you're in lifts.
Each group has its initial in a chip (violet for the group showing), so the squeezed Groups card
still reads. Main buttons (Watch, Resume) are violet; on Home, Live now takes two thirds when chosen.

**Categories inside categories.** Live TV, Movies and Series now show a provider's nested categories,
however many there are: from the provider's own parent links (Xtream), and from shared names such as
"UK | Sports" and "UK | News", which sit under "UK". One level shows at a time: OK on a category
marked › opens it, its name stays at the top as "‹ name" (showing everything inside), and the levels
further out fold into the heading. ◀ or Back goes out a level. Hiding or locking a category also covers
everything inside it.

**Automatic refresh** (Settings): off, each time Hew7 TV opens, or every 6 or 12 hours, day, 3 days or
week (every day to start with), per provider. It runs quietly on the home screen or as the app opens,
never while watching, and keeps the current lists if the provider doesn't answer.

**Switching provider** shows the new one's lists straight away (Home too) and fetches them when they're
due. ▼ on Search, Reload or Settings no longer jumps to a pill.

**Search and Settings** hand focus back to their own button when they close (Reload still starts
afresh on the Home pill, so new content shows from there).

**Title Case for names and labels:** headings, row and tile titles, buttons, tabs, chips and menu
items ("All Movies", "Continue Watching", "Playlists & Account"); descriptions and messages stay as
sentences, and names from the provider stay as sent.

**Fixes:** moving along a row of posters (Movies, Series, Home) no longer nudges every row a few pixels on each
step: a list moves only when the poster in focus is cut off, entering a row shows all of it at once,
and the scroll is one even slide instead of a spring; in Live TV, ◀ or Back from the channels now reaches the group being shown even when it had scrolled
out of the groups list (likewise the category chips in Movies and Series); the Audio options list every audio track in the video, marking any this TV can't play, and the info
card counts them all; after typing in Search (or any field) and closing the keyboard with its own Back, ▼ now moves to the
results instead of being kept by the field; the Seasons pills were cut off when focused; the "no favourites", "Loading channels…" and "No live channels" messages sat off-centre.

**DASH streams play** (channels whose address ends in .mpd, and streams a server sends as DASH).

**Fix:** a channel in a stream format the app doesn't carry (such as Smooth Streaming) showed the format message
in one place but closed the app in another; it now always shows the message.

## Development build 3 — 27 October 2026

**Packages:** a third way to set up, beside Login and Playlist link. A package has a name, a main
server and up to four backups ("Add another server"), all with the same username and password.
Hew7 TV uses the main server first; when it stops answering (on loading or while playing) the next
one takes over, and it goes back to the main one when that works again (checked every few minutes).

**Several providers:** up to 10 logins, playlists and packages can be saved under Settings →
Playlists & account, each with its own lists, favourites, hidden and locked groups, history and
guide. Hew7 TV opens on the one you used last and changes only when you switch. Switching needs no
PIN; with parental lock on, adding, editing or removing a provider does.

**Player options (▼ or the remote's Menu button while watching):** audio track, subtitles (with
small, medium or large text), picture shape (Original, Fill screen, Stretch, 16:9, 4:3) and quality
when the stream offers more than one. The picture shape is remembered for each film, series and
channel; the audio and subtitle languages you pick become the preferred ones for later videos.

**Dolby, DTS and HDR to the TV:** tunnelled playback is on by default, so the TV handles picture
and sound on its own hardware path and shows its own Dolby and HDR badges. If a stream won't play
tunnelled, Hew7 TV quietly plays it the ordinary way. Settings → Audio & video picks how Dolby and
DTS leave the TV: Automatic, Always to soundbar, or Decode on the TV. The info card says what
really happened to the sound: sent untouched to the TV or soundbar, or decoded on the TV.

**DTS and TrueHD everywhere:** Hew7 TV now carries its own sound decoders (FFmpeg, LGPL 2.1, built
without any GPL parts) for DTS, Dolby TrueHD, Dolby Digital and Digital Plus. They are used only
when neither the TV nor a soundbar can play the sound; the info card then says "Sound: decoded by
Hew7 TV". Source, licence and build steps are in `third_party/ffmpeg`.

**Original picture shape:** the picture now keeps its own shape by default (4:3 shows with bars
instead of being stretched).

## Development build 2 — 27 October 2026

**The canvas design, on the TV:** a shared top bar (Home, Live TV, Movies, Series in a capsule;
the clock; round Search, Reload and Settings buttons) on every main screen.

- **Home:** a large Continue watching card (Resume plays a film straight away) beside a Live now
  card, then Favourite channels, Movies and Series.
- **Live TV:** Favourites and Recently watched groups, taller channel rows with times and progress,
  and a preview panel with Watch, TV guide and ♥.
- **Movies and Series:** a large card for the poster in focus, groups as chips, poster rows.

- **Setup:** the same layered look as the rest of the app: white cards on the background, Login
  and Playlist link as tiles (the chosen one ticked), grey fields, and a card on keeping your
  login private. Loading and the unencrypted-connection warning are cards too.
- **Settings:** a side panel over the current screen, with tiles that show each setting's value
  (Playlists & account, Refresh content, Theme, Parental lock, Hide groups, About). Theme changes
  in place; the others open inside the panel, and Back returns to the tiles.
- **Search:** the same side panel, with results listed by Channels, Movies and Series. Nothing
  you type is saved.
- **Player:** a light info card with the channel logo or poster, the programme or title, picture
  and sound badges, the audio language and how many audio and subtitle tracks there are, a
  progress bar and the remote keys. A LIVE pill shows on live TV.

**Favourites:** ♥ a channel in Live TV; favourites get their own group and lead the home screen.

## Development build 1 — 27 October 2026

**Set up:** an Xtream login or an M3U playlist link, encrypted on the TV with its secure key store.
Encrypted connections first; plain http only after a clear warning, and only for that provider.

**Live TV:** groups, channel list with what's on now, details with Now/Next, number entry, and a
full-screen player that changes channel with ◀ ▶ or Channel ▲▼. Dolby, DTS and HDR are passed to
the TV and soundbar, and the info bar shows what the stream really carries (4K, HDR10, Dolby
Atmos, 5.1…).

**TV guide:** read from the provider (Xtream) or the playlist's guide link, refreshed in the
background every 12 hours; guide grid with reminders that pop up while Hew7 TV is open.

**Movies and series:** poster grids by group, Continue watching, movie pages and series pages with
seasons and episodes, resume points, and the next episode starting by itself.

**Home, search and settings:** home rows, search across everything, parental lock (PIN with
lockout; locked groups need it and stay out of lists and search), hidden groups, Match Hew7 /
Light / Dark theme, and Hew7's font.

**Security:** only the internet permission; strict parsers with size limits for everything a
provider sends; no requests into the home network unless the provider lives there; nothing in
backups; release builds log nothing.
