# PostPilot Scheduler — Android app

Phone-local TikTok scheduler. No cloud, no hosting, no server: the app
runs on Ramla's phone and posts her **Selected** queue items at their
scheduled time through TikTok's official Content Posting API.

- **Daily capacity:** 5 video posts **and** 5 picture posts, kept separate.
  Each item is **Prepared / Selected / Skipped** — only **Selected** posts
  go out.
- **Package:** `com.zramla717star.postpilot`
- **minSdk 26, targetSdk 34, version 1.1.0 (versionCode 11)**

## What is inside

- **Queue screen** — today's 5 video + 5 picture slots, animated
  paper-plane hero (3D-style, Canvas-drawn), tap a card to cycle
  Prepared → Selected → Skipped.
- **Add post** — video file picker (copied into app-private storage) or
  photo URLs (must be from `https://zramla717star.github.io/postpilot/`,
  1–35 photos), caption + hashtags + date/time, plus a small
  caption/hashtag idea helper (hook-style suggestions only — it never
  changes posting logic, quotas or API flows, and never auto-posts).
  Audit-ready compose screen (v1.0.9): "Posting as" creator nickname,
  Privacy Status dropdown with no default, interaction toggles (all OFF
  by default), Music Usage Confirmation text, Content Disclosure
  setting, and a content preview.
- **Settings** — TikTok Client Key/Secret entry (stored encrypted
  on-device only, never in code), Connect TikTok button + manual
  code-paste login (see "Logging in" below), connection status +
  token expiry, exact-alarm setting shortcut, and the TikTok-audit
  toggle ("TikTok audit passed — allow public posts", OFF by
  default; while OFF every post goes out private, SELF_ONLY).
- **History** — publish ID (tap to copy), TikTok status, and the
  public vs private (SELF_ONLY) note.
- **About** — the known limits, in plain words.

## How it posts (mirrors the web backend in `~/workspace/postpilot/`)

1. OAuth Login Kit → tokens saved encrypted (AndroidKeyStore AES-256-GCM).
   Access token 2 h, refresh token 180 d; **every refresh returns a new
   refresh token and the old one is discarded at once** (TikTok rule from
   1 Dec 2026).
2. Before every post: `creator_info` / `creator query`.
3. Video: Direct Post, `FILE_UPLOAD`, chunked PUT per TikTok's 5–64 MB
   chunk rules (`planVideoUpload`, v1.0.8).
4. Pictures: `PULL_FROM_URL` only, URLs validated against the verified
   domain above.
5. Status polling up to ~9 minutes. One retry on transient failure
   (after 5 min), then the item is marked **Failed** with the error code.
6. Rate limit respected: max 6 init requests per minute per token.

Scheduling uses **AlarmManager exact alarms + a 15-minute sweeper** and a
`BOOT_COMPLETED` receiver (no WorkManager — see "Building" for why).

## Building

### On this VM (no Gradle — see note below)

```bash
cd ~/workspace/postpilot-android
./build.sh
# -> app/build/outputs/apk/debug/app-debug.apk  (~0.8 MB)
```

`build.sh` needs JDK 17, Android SDK (platform `android-34`,
build-tools `34.0.0`) and Kotlin 2.0.20. It looks for them at
`~/workspace/.jdks/jdk-17.0.21+9`, `~/workspace/.android-sdk` and
`~/workspace/.gradle-dist/kotlinc`, or honours `JAVA_HOME`,
`ANDROID_HOME`, `KOTLINC_HOME`. Steps: aapt2 compile/link →
kotlinc → d8 → zipalign → apksigner (debug key, generated on first run
at `debug.keystore`).

### In Android Studio (normal machine)

Open the project folder, let it sync Gradle (AGP 8.5.2 / Kotlin
2.0.20, **zero third-party dependencies**), then Run or
`./gradlew assembleDebug`.

**Why no Gradle on this VM:** the VM's sandbox intercepts Java
loopback TCP, so the Gradle daemon protocol fails
("Unexpected type tag 109") — proven, not a config mistake. The
manual build uses the same sources and the same SDK, one process at a
time. The Gradle files are kept as the Android Studio reference.

> Known build warning (harmless): d8 prints "Unexpected error during
> rewriting of Kotlin metadata" for several classes — R8 bundled with
> build-tools 34.0.0 predates Kotlin 2.0. The dex is produced and
> verified; see `BUILD_REPORT.md`.

## Installing the APK

1. Copy `app/build/outputs/apk/debug/app-debug.apk` to the phone.
2. On the phone, tap the APK → allow "Install unknown apps" for the
   file manager if asked → Install.
3. Open **PostPilot Scheduler** → Settings → enter **Client Key** and
   **Client Secret** → Save.
4. Allow **exact alarms** (Settings screen button) and notifications
   when asked, so posts go out on time.

## Logging in (web redirect + manual code paste)

**No change in the TikTok developer portal is needed.** The app logs
in through the already-registered Web redirect URI, so there is no
Android platform to add, no Play Store URL, no App Link and no
re-review. (Adding Android was tried and is blocked by the portal:
it requires a Play Store URL and an https App Link redirect.)

1. In the app: **Settings → Connect TikTok** — tap it ONCE. TikTok's own login page
   opens in the browser — sign in there (OAuth only; the app never
   asks for a TikTok password, and never stores one). Settings shows
   "Login link pending — valid until …" while the login is waiting;
   tapping Connect again simply reopens the same link.
2. After login, TikTok lands on
   `https://zramla717star.github.io/postpilot/?code=...&state=...`
   Copy the **whole link** from the address bar.
3. Back in the app, **Settings → Step 2 — paste the code from
   TikTok**: paste the whole link in the first box — the code and
   the state are filled in for you (you can also paste them
   separately). Tap **Connect with pasted code**. The code works once
   and expires in 10 minutes, so paste it right away. The state is
   checked (single-use, constant-time compare) exactly like the web
   app's `/auth/callback` form.
4. The app shows "Connected to TikTok ✓". Tokens are saved encrypted
   (AndroidKeyStore AES-256-GCM) and refresh themselves (2-hour
   access / 180-day refresh; every refresh returns a new refresh
   token and the old one is discarded at once).

> **v1.0.2 fix (18 Nov 2026):** the first live login failed with
> "Code expired or did not match". The authorization code in TikTok's
> redirect URL is URL-encoded (`%2A` for `*`, `%21` for `!`), and
> v1.0.1 sent the pasted code verbatim — the token request then
> encoded it again (`%252A`), so TikTok saw a different code and
> rejected it. v1.0.2 decodes the pasted code and state once before
> the exchange, and accepts the full redirect link pasted in either
> box (it is split into code + state automatically). If a code ever
> fails again, tap Connect TikTok for a fresh one and paste it fast,
> within 10 minutes.

> **v1.0.3 fix (18 Nov 2026):** the login failed a second time with
> the same toast, using a FRESH code and state pasted 3 minutes
> after tapping Connect — so expiry was not the cause. The state
> check itself was the problem, in two ways, both proven by testing
> the real code: (1) the app wiped the stored login state BEFORE
> checking it, so one failed attempt killed the pending login and
> every retry failed too; (2) every Connect tap made a NEW state,
> silently killing the link from the previous tap. v1.0.3 keeps the
> pending login on a failed attempt (it is cleared only on a
> successful login or on expiry), reuses a still-valid pending
> login when Connect TikTok is tapped again, tells expiry and
> mismatch apart in its messages, and shows "Login link pending —
> valid until …" in Settings. Tap Connect TikTok ONCE, approve,
> paste the link, tap Connect with pasted code — fast, within 10
> minutes.

> **v1.0.4 fix (18 Nov 2026):** the first real picture post was
> rejected by TikTok with `invalid_params`. The app used to OMIT
> `privacy_level` from post_info when TikTok's creator_info returned
> no privacy options — and TikTok rejects the call when the level is
> missing. v1.0.4 NEVER omits it: with no options offered it sends
> `SELF_ONLY` (unaudited clients can only post private anyway). A
> failed post now also shows TikTok's own error message on the Queue
> card and in History ("Failed: invalid_params — …"), and a failed
> card has a **Retry** button — tap it and the post is attempted
> again at once (the 15-minute sweeper retries it on its own too).
> Nothing needs re-entering after updating: login, Key/Secret and
> the queue all survive the install.

> **v1.0.5 fix (18 Nov 2026):** the v1.0.4 retry failed AGAIN with
> `invalid_params` — but now TikTok's message was visible:
> "The request parameter type is incorrect". The photo-post payload
> violated TikTok's own photo-post reference in three ways, all
> fixed here: (1) `source_info.photo_images` must be a list of plain
> URL strings — the app sent objects `[{"image_url": ...}]`;
> (2) photo `post_info.title` is limited to **90** characters (the
> app sent the whole caption + hashtags, ~160 chars) — the title is
> now cut at a word boundary to ≤90 and the FULL caption + hashtags
> go in the `description` field (max 4000); (3) photo post_info must
> NOT contain `disable_duet` / `disable_stitch` — dropped for photo
> posts only (video posts keep them). Top-level `is_aigc: true` is
> now sent for photo posts (the photos are AI-generated). The video
> init path is unchanged. To retry: install v1.0.5 over v1.0.4 and
> tap **Retry** on the same failed post — the app rebuilds
> title/description from the saved caption, so there is no need to
> delete and re-add the post.

> **v1.0.6 fix (18 Nov 2026):** the v1.0.5 retry got past
> `invalid_params` but TikTok blocked the init with
> `unaudited_client_can_only_post_to_private_accounts` (403) — even
> after the TikTok account was set to private. TikTok's Content
> Sharing Guidelines impose TWO rules on unaudited clients: the
> account must be private AND the post must be `SELF_ONLY`. The app
> still preferred `PUBLIC_TO_EVERYONE` whenever creator_info
> offered it (it offers it even to unaudited clients) and fell back
> to the first offered level otherwise — either can violate rule
> (2). v1.0.6 forces `SELF_ONLY` while the app is unaudited,
> whatever creator_info returns. A new persisted setting
> `auditPassed` (default OFF) lives in Settings as "TikTok audit
> passed — allow public posts": leave it OFF until TikTok approves
> the Content Posting API audit; only then does the app use the
> options-based rule again (prefer PUBLIC if offered, else first
> offered). The photo payload, error display, Retry button and
> everything else from v1.0.5 are unchanged. To retry: install
> v1.0.6 over v1.0.5 (login, Key/Secret and queue survive), leave
> the audit toggle OFF, make sure the TikTok account is private,
> and tap **Retry** on the same failed post.

> **v1.0.7 fix (18 Nov 2026):** the first real picture post
> published fine but had no song. Photo `post_info` now sends
> `auto_add_music: true`, so TikTok adds music to photo posts
> itself. Honest limit: the API has no way to pick a specific song
> for a photo post (no `music_id` in the photo schema) — TikTok
> chooses the track. The already-published test post will NOT gain
> music retroactively; music applies to the NEXT photo post. To
> hear it, queue a new picture post. The old post stays silent, and
> a song can be added to it manually inside the TikTok app if
> wanted. Everything else from v1.0.5/v1.0.6 is unchanged. To
> update: install v1.0.7 over v1.0.6 (login, Key/Secret and queue
> survive).

> **v1.0.8 fix (18 Nov 2026):** the first video test post (GTA6 clip,
> 22:50) failed with `invalid_params — The chunk size is invalid`.
> Cause: the app uploaded video in fixed 1 MiB chunks, below
> TikTok's 5 MB minimum (Direct Post reference, 27 Oct 2026; Media
> Transfer Guide, 4 Aug 2026). Now `planVideoUpload()` computes the
> plan from the real file size: a file up to one 10,000,000-byte
> chunk goes as a single whole-file chunk (chunk_size = file size);
> larger files use 10,000,000-byte chunks, total_chunk_count =
> floor(size / 10,000,000), the final chunk absorbing the remainder
> (docs example: 50,000,123 bytes → 5 chunks of 10,000,000 ×4 +
> 10,000,123). Each PUT sends one chunk with exact Content-Length
> and Content-Range; TikTok answers 206 per non-final chunk, 201
> when done. The web mirror `tiktok_api.py` was fixed the same way.
> Photo path, SELF_ONLY rule, audit toggle, auto_add_music and
> everything else from v1.0.5/v1.0.6/v1.0.7 are unchanged. To retry:
> install v1.0.8 over v1.0.7 (login, Key/Secret and queue survive)
> and tap **Retry** on the same failed video post — do NOT
> delete/re-add it. The video post will be private (SELF_ONLY)
> until the audit passes.

> **v1.0.9 — audit-ready compose screen (18 Nov 2026):** picture and
> video test posts both publish, but the Add-post screen had none of
> the Content Sharing Guidelines' Required UX Implementation, which
> the Content Posting API audit checks. Now the screen fetches
> `creator_info` when it opens and shows "Posting as: \<nickname\>"
> (falls back to "(could not load — check connection)" offline, and
> composing still works); Privacy Status is a dropdown fed by
> `privacy_level_options` with NO default — the post cannot be saved
> until the user picks one, and while unaudited any non-Only-me pick
> shows a warning and is saved as SELF_ONLY anyway; interaction
> toggles (Allow Comment / Duet / Stitch — photo posts show Comment
> only) all start OFF and map to `disable_*`, and any interaction
> TikTok disabled for the account is forced OFF with an explanation;
> the exact Music Usage Confirmation text is shown before saving; the
> Content Disclosure toggle (OFF by default) offers "Your brand" and
> "Branded content" — saving is blocked until one is picked, branded
> content shows the Paid Partnership / Promotional content notes, and
> branded content cannot be saved while unaudited (it cannot be
> private); a preview shows the photo (from its URL) or the video's
> name, size and duration. The chosen privacy level is stored on the
> saved item and honoured at publish time when audited and offered;
> the unaudited SELF_ONLY rule still wins at publish time. No
> promotional watermark, logo or branding is added anywhere, and
> posting logic, OAuth, tokens, quotas, scheduling and the v1.0.5–
> v1.0.8 payload schemas are unchanged. To update: install v1.0.9
> over v1.0.8 (login, Key/Secret and queue survive). For the audit
> demo video, record the phone screen showing Connect/authorization,
> the Add-post screen (nickname, privacy selection, toggles), and the
> Retry → Posted flow.

## First test

1. **+ Add** → picture post → photo URL
   `https://zramla717star.github.io/postpilot/test-photo.jpg`
   (the live Hidden History test photo), caption, a time a few
   minutes ahead → mark it **Selected**.
2. At its time the app publishes it. Check it in the TikTok app:
   the first post may be **private (SELF_ONLY)** until TikTok's
   content audit passes — that is expected, not a bug. History in
   the app shows the publish ID, status and privacy.
3. Then do the same for **1 video test**. After both pass, use the
   daily queue: 5 videos + 5 picture posts, Selected only.

## Known limits (also shown in the app's About screen)

- **The phone must be ON and ONLINE at post time.** There is no
  server; nothing posts while the phone is off or offline. A failed
  Selected post is retried automatically by the 15-minute sweeper,
  and a failed card has a **Retry** button for an immediate retry.
  Only transient failures get one extra retry 5 minutes later.
- **First post may stay private.** TikTok keeps a new app's first
  posts `SELF_ONLY` (private) until its content audit passes. This is
  expected, not a bug — check History for the privacy note.
- **Exact alarms need permission** on Android 12+. Without it, posts
  may be delayed; the app asks for it in Settings.
- **Photo posts only work from the verified domain**
  `https://zramla717star.github.io/postpilot/` (TikTok rule).
- **Video files** are copied into the app's private storage, so the
  original file can be deleted after adding.
- Debug build only — for a Play Store release, build a signed release
  APK/AAB with a release key. (The debug keystore fingerprints are
  kept below for reference only; the portal needs nothing for this
  login flow.)

## Debug keystore fingerprints (reference only — nothing to enter anywhere)

- SHA-256: `FA:38:07:A6:44:35:20:97:7E:4E:05:D6:4B:38:9B:60:A3:98:CD:1E:97:23:22:9C:92:16:42:78:4D:B2:F7:2E`
- MD5: `D1:C3:67:11:26:11:7A:B7:FA:F5:6F:65:33:80:69:B7`
- Keystore: `debug.keystore` in this repo (alias `postpilot-debug`).

## Design

- Brand: navy `#0b2545` / blue `#1b6ca8` / sky `#4da3d8`, paper
  `#f6f8fb`, ink `#10233d`. Tokens in `assets/design-tokens.json`.
- Icon: adapted from `~/workspace/postpilot/icon_clean_white.png`
  (white corners, no black corners — verified pixel by pixel).
- One primary action per screen, min 48 dp touch targets, system
  sans + monospace (IDs only) — max 2 font families.
- Button system (v1.1.0): primary navy CTA 52 dp / 16 dp radius,
  secondary white + navy border, ghost blue text, danger outline;
  every button has a pressed state and a pale disabled state;
  bottom nav has vector icons, active item navy, "+ Add" is a
  filled navy pill. Status chips are colored pills (Prepared /
  Selected / Skipped / Posted / Failed). Flat Design, 8 dp grid,
  16 dp screen margins, white cards with 1 dp border + 16 dp
  radius, type scale 24 / 16 / 14 / 12 sp, contrast ≥ 4.5:1.
- The 3D-style animated paper-plane hero lives only on the Queue
  screen; the queue itself stays clean and scannable.

## Files

```
app/src/main/
  AndroidManifest.xml          MainActivity (launcher; no deep link —
                               login is web redirect + code paste),
                               PostService, PostReceiver, BootReceiver, SweeperReceiver
  java/com/zramla717star/postpilot/
    data/      Model.kt, TikTokApi.kt, SecurePrefs.kt, QueueStore.kt, CaptionIdeas.kt
    scheduler/ AlarmScheduler.kt, Receivers.kt, PostService.kt
    ui/        MainActivity.kt, QueueManager.kt, PlaneHeroView.kt,
               QueueScreen.kt, AddPostScreen.kt, HistoryScreen.kt, SettingsScreen.kt
  res/         layouts, drawables, colors, themes, strings, mipmaps (icon)
assets/design-tokens.json
build.sh                       manual offline build
README.md                      this file
BUILD_REPORT.md                what was built, what was verified, what is still open
```
