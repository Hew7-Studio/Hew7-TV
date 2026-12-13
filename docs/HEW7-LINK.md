# Hew7 link-up

Hew7 TV can match Hew7's look and receive the remote's Guide button, once Hew7 itself (1.0.2 or
newer) supports it. The Hew7 side isn't released yet; its changes are in
[`hew7-1.0.2-link.patch`](hew7-1.0.2-link.patch), ready to apply to the Hew7 repository
(`git apply docs/hew7-1.0.2-link.patch` from Hew7's folder). It adds:

- **AppearanceProvider** (`dev.hew7.launcher.appearance`): read-only; answers only "light or dark
  right now" (Auto resolved with sunrise and sunset) and the font's name. Every write is refused.
- **Guide button forwarding**: the TV keeps the Guide button for itself, so Hew7 Helper (which sees
  buttons first) hands it to Hew7 TV with the `dev.hew7.tv.action.GUIDE` intent, explicitly
  addressed to `dev.hew7.tv`, and only while Hew7 TV is the app on screen.

## How Hew7 TV protects itself

- Before reading anything, Hew7 TV checks that `dev.hew7.launcher` is signed with Hew7's release
  certificate (SHA-256 pinned in `Hew7Link.kt`; debug builds also trust the development key) and
  that the provider's authority belongs to that package. Anything else is ignored.
- Only known values are accepted (LIGHT/DARK and the eight bundled font names).
- The Guide intent carries no data and only opens the guide; locked and hidden groups stay out.

Hew7 TV bundles the same open-licence fonts as Hew7 (see NOTICE), so nothing but a font *name*
crosses between the apps.
