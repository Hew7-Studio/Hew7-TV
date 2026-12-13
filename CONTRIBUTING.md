# Contributing to Hew7 TV

Thanks for helping. Bug reports, ideas and code are all welcome.

## Before you post anything

Hew7 TV is a **player only**, so please never share in an issue, pull request, log or screenshot:

- your provider's address, username, password, playlist link or portal address,
- a MAC address, device ID or serial number,
- stream links, or your IP address.

Cover them up first (for a MAC, the last two pairs are enough to tell devices apart). Security
problems go through the private form described in [SECURITY.md](SECURITY.md), never a public issue.

## Reporting a bug or asking for a feature

Use the issue forms. For a bug, say which device and version (Settings shows the version), what you
did, what you expected and what happened. Requests to add channels, playlists or providers will
be closed: Hew7 TV doesn't include or recommend any.

## Contributing code

1. Open an issue first for anything bigger than a small fix, so we can agree on the approach.
2. **Write every line yourself.** Don't copy code from other IPTV apps or players, even
   open-source ones; describing a feature you saw elsewhere is fine. Libraries come in only through
   `gradle/libs.versions.toml`, pinned and checksum-verified.
3. Keep changes small and focused, and follow the style of the code around them.
4. Run the tests before opening a pull request:

   ```powershell
   .\gradlew.bat :core:jvmTest :desktop:test
   .\gradlew.bat :app:lintDebug
   ```

5. Add a test for new logic, especially anything that parses provider data or touches the network.

### Rules every change must keep

- Provider data (names, links, logos, guide files) is untrusted: check sizes, accept only `http`
  and `https`, and never render it as a web page.
- Logins stay encrypted on the device and never appear in logs; logs never contain an address,
  host, token or MAC.
- No plain-HTTP connection without the viewer agreeing to it.
- No ads, analytics, tracking or new permissions.
- On TV, everything must work with a remote: every screen reachable and usable with the arrow
  keys, OK and Back.
- It must run smoothly on low-cost TVs.

By contributing you agree that your work is licensed under the project's
[GNU GPL version 3](LICENSE) with the
[additional terms](ADDITIONAL-TERMS.md).
