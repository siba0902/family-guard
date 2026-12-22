# Family Guard

A private, sideloaded parental-control app for your own child's Android phone. Built on the
ReelStop screen-time engine, with parent features added. **Visible app — the child should know
it's installed.**

## Features
- **Screen-time + reels limit** — sends the phone Home after a reel/time limit on Instagram,
  YouTube, Facebook, Snapchat, Moj, Josh. Parent PIN, breaks and strict mode.
- **SOS + location** — a big SOS button texts a Google Maps link of the phone's location to the
  parent number. Optional auto-send every N minutes (best while the phone is in use).
- **Call log + SMS log** — parent-only, PIN-protected, read-only view of recent calls and texts.
- **Block unsafe websites** — one screen that sets Android's built-in **Private DNS** to a free
  family filter (Cloudflare Family or CleanBrowsing). No VPN, blocks adult sites phone-wide.

## Important
This build uses **SMS and Call-Log permissions**, so Google Play Protect may warn when you
install the APK ("app from unverified developer" / "harmful app"). That is expected for a
sideloaded family app — choose **Install anyway**. These features are **not allowed on the
Play Store**, which is why this is kept separate from ReelStop.

What Android does **not** allow (so this app does not do): recording calls, or reading WhatsApp
calls/messages (WhatsApp is end-to-end encrypted).

## Setup on the child's phone
1. Install the APK (Install anyway past the Play Protect warning).
2. Open the app → allow Usage access + Display over other apps → turn Protection on.
3. **Open parent tools → set a parent PIN** (so the child can't change settings or read logs).
4. Set the **parent phone number** for SOS.
5. **Block unsafe websites** → open Private DNS → paste `family.cloudflare-dns.com` → Save.

## Your own logo
Replace `app/src/main/res/drawable/ic_launcher_foreground.xml` with your logo, or drop PNGs into
`app/src/main/res/mipmap-*/ic_launcher.png`. Rebuild and the new icon is used.

## Build
Every push to `main` builds `FamilyGuard-test.apk` on the `apk` branch (GitHub Actions) — no
Android Studio needed.
