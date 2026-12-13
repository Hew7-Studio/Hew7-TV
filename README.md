# Hew7 TV

**An IPTV player for Android TV, Google TV, Android phones and Windows, built to sit beside the
[Hew7 Launcher](https://github.com/Hew7-Studio/Hew7-Launcher).**
Live TV with a channel browser and TV guide, films and series as posters, MAG portals that work the
way a MAG box does, Dolby, DTS and HDR passed straight to your TV and soundbar, and a look that
follows Hew7's theme and font.

> Hew7 TV is a **player only**. It contains no channels, streams or playlists. You sign in with
> the details your own TV provider gave you.

**Version 2.0.** Each build is numbered 2.0.*n*, where *n* counts the commits. See [CHANGELOG.md](CHANGELOG.md).

## Screenshots

![Home: a film to resume and what's on now on your favourite channels](docs/screenshots/home.png)

| | |
|---|---|
| ![Live TV with what's on now](docs/screenshots/live-tv.png) | ![TV guide](docs/screenshots/tv-guide.png) |
| ![Films with Continue Watching](docs/screenshots/movies.png) | ![A film's page](docs/screenshots/film-page.png) |
| ![Settings](docs/screenshots/settings.png) | ![Hew7 TV asks before using a connection that isn't encrypted](docs/screenshots/security-prompt.png) |

Taken on an Android TV with a demo playlist: the films are Blender Foundation open movies
(*Big Buck Bunny*, *Sintel*, *Tears of Steel*, © Blender Foundation, [CC BY](https://creativecommons.org/licenses/by/3.0/)),
the channels are public test streams, and the TV guide is made up for the demo.

## Install with ADB

Hew7 TV can be installed over the home network from a Windows PC, a Mac or an Android phone, with no
USB stick or app store. To put it on the phone itself, just open the `.apk` on the phone and allow
the install when Android asks; no ADB is needed for that.

**1. Turn on debugging on the device** (once):

| Device | Steps |
|---|---|
| Android TV / Google TV | Settings → System → About → select **Android TV OS build** 7 times. Then Settings → System → Developer options → turn on **USB debugging** (and **Network debugging** or **Wireless debugging** if listed). The IP address is in Settings → Network. |
| Fire TV | Settings → My Fire TV → About → select the device name 7 times. Then Developer options → turn on **ADB debugging**. The IP address is in About → Network. |
| Android phone (11 or newer) | Settings → About phone → tap **Build number** 7 times. Then Developer options → turn on **Wireless debugging** and open it: note the **IP address & Port**, and choose **Pair device with pairing code** for the pairing address and code. |

**2a. From a Windows PC**, get Google's [Android SDK Platform-Tools](https://developer.android.com/tools/releases/platform-tools)
(it contains `adb`) and the Hew7 TV `.apk` from [Releases](../../releases). Then, in PowerShell:

```powershell
# A TV or Fire TV (port 5555 is assumed):
.\tools\install-with-adb.ps1 -Device 192.168.1.50 -Apk .\Hew7-TV-2.0.x.apk

# A phone or Google TV with Wireless debugging (pairing is needed once):
.\tools\install-with-adb.ps1 -Device 192.168.1.60:41235 -PairAddress 192.168.1.60:37099 -PairCode 123456 -Apk .\Hew7-TV-2.0.x.apk
```

Or with `adb` alone: `adb connect 192.168.1.50:5555`, then `adb install -r Hew7-TV-2.0.x.apk`.

**2b. From a Mac**, install `adb` with [Homebrew](https://brew.sh) (`brew install android-platform-tools`),
or unzip Google's [Platform-Tools for Mac](https://developer.android.com/tools/releases/platform-tools)
and run `./adb` from that folder. Download the `.apk` from [Releases](../../releases), then in Terminal:

```sh
cd ~/Downloads

# A TV or Fire TV:
adb connect 192.168.1.50:5555
adb install -r Hew7-TV-2.0.x.apk

# A phone or Google TV with Wireless debugging (pairing is needed once):
adb pair 192.168.1.60:37099 123456
adb connect 192.168.1.60:41235
adb install -r Hew7-TV-2.0.x.apk
```

**2c. From an Android phone** (to install on a TV): get [Termux](https://f-droid.org/packages/com.termux/)
from F-Droid (the Play Store version is out of date), download the `.apk` from [Releases](../../releases)
on the phone, then in Termux:

```sh
pkg install android-tools   # adds adb, once
termux-setup-storage        # lets Termux read your Downloads folder, once
cd ~/storage/downloads

adb connect 192.168.1.50:5555
adb install -r Hew7-TV-2.0.x.apk
```

For a Google TV with Wireless debugging, run `adb pair <pairing address> <code>` and then
`adb connect <IP address & Port>` first, as on the Mac. The phone and the TV must be on the same Wi-Fi.

**3. Accept the prompt** "Allow debugging?" on the device the first time (tick *Always allow from this
computer*, or *from this device* when it is a phone). Running the same command again updates the app and keeps your settings and sign-ins.

> Debugging lets any computer or phone you allow control the device. Allow only your own, and turn debugging off
> again in Developer options when you don't need it.

## Using Hew7 TV

1. **Set up:** choose how your provider signs you in and press **Connect**:
   - **Login**: an Xtream server address, username and password.
   - **Package**: a name, a main server and up to nine backups sharing one login (10 servers in all).
   - **Playlist link** (M3U), or a **playlist file** picked from the device.
   - **MAG portal**: the portal address and the MAC address your provider registered (and, if
     they gave them, the serial and device IDs). Hew7 TV signs in as a MAG box would.

   Up to 10 providers can be saved and switched in Settings → Playlists & Account. Logins are
   encrypted on the device and never leave it. If a provider only works without encryption (http),
   Hew7 TV says so and asks before going on. **Remove and Log Out** forgets a provider and
   everything tied to it (and ends a portal's session at once).
2. **The top bar** holds the sections, named as your provider names them: Home, Live TV (or TV),
   Movies (or Video Club), Series, and on a portal Radio and TV Archive when it has them; round
   Search, Reload and Settings buttons sit by the clock.
3. **Home** shows where you left off: Continue Watching, what's on your favourite channels, recent
   channels, and new films and series (a portal's Home keeps to where you left off).

| Where | Remote |
|---|---|
| Top bar | **◀ ▶** sections · **OK** open · **▼** into the section |
| Live TV list | **OK** watch · **0–9** jump to a channel number · **◀** groups · **▶** Watch, TV guide and ♥ favourite |
| Watching live TV | **◀ ▶** or **Channel ▲▼** change channel · **0–9** number · **▲ ▼** info bar · **⏪ ⏩** rewind, where the stream allows |
| TV guide | **◀ ▶** programmes · **▲ ▼** channels · **Channel ▲▼** page · **OK** watch, catch up or set a reminder |
| Films and episodes | **OK** pause · **◀** back 10 s · **▶** ahead 30 s (only a slim seek bar shows) · **Back** leave, where you stopped is kept |
| While watching | **▼** or **Menu**: Options (audio, subtitles, picture shape, speed, sleep timer) · **▲** info |

On a phone or a touch screen: tap for the controls, double-tap the sides to skip, swipe sideways to
seek (the seek bar follows your finger), swipe up for Options.

**Categories organise themselves**, as deep as the provider goes: names sharing a prefix
("UK | News", "[EN] Action", "EN Drama") gather into a level of their own, a prefix every category
shares is dropped, and empty ones are left out. Coming back from a title or channel lands on it again.

### MAG portals

A portal works the way a MAG box does: one session kept alive in the background, films and series
fetched a page at a time as you browse (counts show with a **+** while more is to come), series kept
in Video Club as the portal arranges them (Series shows only when the portal has its own Series
section), and Radio and **TV Archive** sections when the portal has them. TV Archive lists the
channels that keep an archive, the days they go back and each day's programmes; one in the archive
plays like a film. **Settings → Portal** shows your plan, account number and expiry date, the
portal's language, the device identity it knows (only the end of the MAC) and the **Box model**:
Automatic signs in as the newest MAG box first (MAG540) and falls back to older ones the portal
accepts, or you can pick one; the video is fetched as the same box. Messages your provider sends to
the box pop up once.

### Settings

A side panel (**Back** goes back a page): Playlists & Account (each provider's expiry date, reload,
edit, switch, add), Portal (on a portal), Refresh Content and Automatic Refresh, Theme, Font,
Background, Animations, Parental Lock (4-digit PIN, locked groups), Hide Groups, Audio & Video,
Subtitles & Language, Start Screen, Language, Recordings & Downloads, Backup & Restore (encrypted with
your password) and About. With Hew7 1.0.2 or newer, "Match Hew7" follows Hew7's theme and font, and
the remote's Guide button opens the TV guide (see [docs/HEW7-LINK.md](docs/HEW7-LINK.md)).

### Private spaces and the Adult section

Both are opened from **Search** with a code, show nothing anywhere until they are, and lock again
when you leave the app:

- **Private spaces** keep providers, groups and channels hidden or locked behind a 6-digit code,
  with their own lock PIN, separate from Parental Lock.
- **The Adult section** keeps every category marked or named for adults out of all other sections,
  Home and Search. Its code (*#, a four-letter word, *#) and its own 4-digit PIN open an Adult
  section in the top bar with its own home (TV, films and series, its own Continue Watching). It
  locks after the time you choose (15 seconds to 30 minutes untouched). Change its code and PIN in
  Adult Settings; until the PIN is changed, the section reminds you.

Tested with 30,000 channels, 20,000 movies and episodes, and a 288,000-programme guide on a 32-bit
TCL TV: the list loads in under 20 seconds and the guide follows in the background.

## Project layout

| Folder | What's in it |
|---|---|
| `core/` | Logic written once for every system (Kotlin Multiplatform): providers (Xtream, M3U, MAG portals), parsing, category trees, security helpers |
| `shared/` | The screens and data shared by Android and Windows (Compose Multiplatform): sections, settings, players' controls, storage |
| `app/` | The Android TV, Google TV and phone app: Media3 player and Android-only pieces |
| `desktop/` | The Windows app: mpv player, window and installer |
| `design/` | Design tokens (colours, spacing, animation timings) shared by every platform |
| `tools/release.sh` | Copies finished builds into `releases/` (kept out of git), keeping the last three of each |
| `tools/install-with-adb.ps1` | Installs or updates Hew7 TV on a TV, Fire TV or phone over the network (see Install with ADB) |

## Build

Requirements: Android Studio (or JDK 17+) and the Android SDK; JDK 21 for the Windows app.

```powershell
.\gradlew.bat :core:jvmTest :desktop:test      # tests
.\gradlew.bat :app:assembleRelease             # Android app (.apk)
.\gradlew.bat :desktop:packageReleaseMsi       # Windows installer (.msi)
bash tools/release.sh                          # copy both into releases/, named with the version
```

To sign releases with your own key, keep the key and a `keystore.properties` file **outside**
this folder, and point to it from your personal `~/.gradle/gradle.properties`:

```properties
hew7.keystoreProperties=C:/Users/<you>/hew7-keys/keystore.properties
```

## Security and privacy

No ads, tracking or analytics: Hew7 TV connects only to your provider and the image addresses it
lists. Logins are sealed on the device; PINs and codes are kept only as salted hashes; searches that
look like a code never leave the device. See [SECURITY.md](SECURITY.md) for what Hew7 TV promises
and how to report a problem privately.

## Contributing

Bug reports, ideas and code are welcome: see [CONTRIBUTING.md](CONTRIBUTING.md) and the
[code of conduct](CODE_OF_CONDUCT.md). Never post provider details, logins or MAC addresses in an
issue; security problems go through the private form in [SECURITY.md](SECURITY.md).

## License and trademarks

The source code is licensed under the [GNU GPL version 3](LICENSE) (GPL-3.0-only), with the
[additional terms](ADDITIONAL-TERMS.md) GPL section 7 allows. © 2026 Hew7 Studio. In short:

- You may use, study, change and share Hew7 TV, but any copy or changed version you share must be
  released under the same licence, with its full source code.
- It must show **"Based on Hew7 TV by Hew7 Studio"** with a link to this repository in its About
  or Settings screen.
- It must not claim to be Hew7 TV or an official Hew7 app, must be marked as changed, and must use
  its own name and logo ([TRADEMARKS.md](TRADEMARKS.md)).
- It must keep the content and liability statement, and whoever shares it is responsible for it, not
  Hew7 Studio.

**Lawful use and content.** Hew7 TV is only a player. It contains no channels, films or other
content, and Hew7 Studio does not provide, sell, host, check or control any stream, playlist,
portal or provider. Everything Hew7 TV plays comes from a source the user adds themselves.

- Hew7 Studio is **not responsible** for any content played, recorded or shared with Hew7 TV or any
  copy of it, including stolen, pirated or otherwise illegal content, or for any provider a user
  chooses.
- Use Hew7 TV only with services and content you have the legal right to watch. Making sure of that
  is the user's own responsibility. Hew7 Studio does not support piracy in any form.
- The software is provided "as is", without any warranty, and Hew7 Studio is not liable for any
  damage or loss from using it (GPL sections 15 and 16, and the
  [additional terms](ADDITIONAL-TERMS.md#4-content-and-liability-section-7a-and-7f)).
- Anyone who shares a copy or a changed version is solely responsible for it, and for how it is used.

The sound decoders in `third_party/ffmpeg` are FFmpeg, under the LGPL 2.1 (built without GPL parts);
see [third_party/ffmpeg/README.md](third_party/ffmpeg/README.md).

**"Hew7", "Hew7 TV" and the Hew7 logo are trademarks of Hew7 Studio and are not covered by the
license.** If you build your own app from this code, give it a different name, logo and app ID; see
[TRADEMARKS.md](TRADEMARKS.md).
