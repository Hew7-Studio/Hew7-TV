# Security

## Reporting a problem

Please **don't open a public issue** for a security problem. Use GitHub's private
[**Report a vulnerability**](../../security/advisories/new) form on this repository instead.
Include what you found, how to reproduce it, and what an attacker could do with it.
We aim to reply within 7 days and to fix confirmed problems before discussing them in public.

## What Hew7 TV promises

Hew7 TV is a **player only**. It contains no channels, streams, playlists or server addresses;
you bring your own provider.

These are the rules every part of the app is built and reviewed against. While Hew7 TV is in early
development, each one applies from the stage that adds the feature it covers.

- **Your login stays on your TV.** It's encrypted with the TV's hardware-backed Android Keystore,
  never written to logs, and excluded from cloud backups and device transfers.
- **Only one permission:** internet access.
- **Provider data is treated as untrusted.** Channel names, links, logos and guide data are parsed
  with hardened parsers and size limits; only `http` and `https` links are followed; nothing from a
  provider is ever rendered as a web page. The TV guide (XMLTV) is read by a small purpose-built
  reader that skips DOCTYPE declarations unread, so a guide file can't make the TV fetch other
  files or expand entities (no XXE, no "billion laughs"); compressed guides are capped after
  unpacking.
- **Encrypted connections by default.** Some providers only offer plain HTTP, and the Xtream login
  system puts your password in the web address. Hew7 TV never switches to plain HTTP silently: it
  tells you plainly when a connection isn't secure.
- **No ads, analytics or tracking.** Hew7 TV only contacts your provider, and the guide and image
  addresses your provider lists.
- **Parental PIN** is stored only as a salted hash, with a lockout after wrong attempts.
- **Talking to Hew7.** Hew7 TV reads Hew7's theme and font only after checking that Hew7 is signed
  with Hew7's own certificate (pinned), and accepts only known values. See docs/HEW7-LINK.md.

## How the code is kept safe

- Every library version is pinned (`gradle/libs.versions.toml`) and each downloaded file is checked
  against its recorded checksum (`gradle/verification-metadata.xml`).
- The Gradle download is checked against its official SHA-256, and GitHub verifies the wrapper on
  every build.
- GitHub Actions are pinned to exact commits. Dependabot proposes updates as reviewed pull requests,
  and CodeQL scans every change.
- No keys, passwords or provider details are ever committed.
- Releases are signed, with SHA-256 checksums published alongside them.
