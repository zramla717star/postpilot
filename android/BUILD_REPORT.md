# PostPilot Scheduler Android — Build Report (18 Nov 2026)

## v1.1.0 — professional UI redesign: full button system + Flat Design polish (19 Nov 2026)

**Why:** Ramla said the current UI looks plain/common and not professional enough to launch — and that the UI/UX skills installed from GitHub should have been used. This version applies them: `uiux-ui-ux-pro-max` (`references/pro-rules.md`) + the design-system search already run (Flat Design, 8dp grid, 16dp margins, white cards with 1dp border + 16dp radius, type scale 24/16/14/12sp, min 48dp touch targets, contrast 4.5:1, no emoji as icons). Brand locked — navy `#0B2545` / blue `#1B6CA8` / sky `#BFE0F2` / ground `#F6F8FB` / ink `#10233D` only; the teal/orange palette from the skill search was NOT used. The 3D paper-plane hero is unchanged (only its card container was restyled).

**Button system (the focus of this version):**
- **Primary CTA** — navy fill, white text, 16dp radius, **52dp height**, 16sp bold sentence-case text (no ALL-CAPS), 24dp side padding. Pressed = darker navy `#081C33`; disabled = pale grey-blue `#D9E1EA` bg + `#8A9BB0` text, clearly washed out. Used by: Save to queue, Save credentials, Connect TikTok, Connect with pasted code, Disconnect is danger instead (below).
- **Secondary** — white fill, 1.5dp navy border, navy text, same 52dp/16dp/16sp. Pressed = pale sky tint `#E8F2F9`. Used by: Choose video, Caption ideas, Date, Time, Allow exact alarms.
- **Ghost / text** — transparent, blue text, pressed = pale sky tint. Used by: Use this one (idea card), Copy ID.
- **Danger** — white fill, 1.5dp danger border, danger text, pressed = pale red tint. Used by: Disconnect TikTok, Delete (small).
- **Small variants** — same system at 48dp height / 13sp text / 16dp side padding: Retry (secondary), Delete (danger), Copy ID + Use this one (ghost).
- **Disabled state** is a real state everywhere: Save stays disabled until a privacy level is picked (audit rule, unchanged) and Connect stays disabled until Key/Secret are saved — both now render pale and unmistakably inactive instead of looking like a normal button.
- **Hashtag chips** (created in code) are light sky pills now, not navy CTAs.

**Bottom nav (polished):** 1dp divider above the bar; each of the 5 items has a 24dp stroke vector icon (list / plus-in-circle / clock / sliders / info — one consistent 2dp-stroke family, no emoji) above a 12sp sentence-case label; active item = navy text + navy icon + bold, inactive = muted (`nav_item_text` state list, `isSelected` set from `MainActivity.showScreen`); **"+ Add" is a filled navy pill** with white icon/text so the primary action stands out. Bar is 64dp with 4dp insets; every item keeps a 48dp+ touch target.

**Screens (visual layer only):**
- **Queue** — hero container restyled (gradient radius 24→16dp to match cards, faint white edge); quota line is now a navy-bold pill; "Today's posts" section label (12sp caps blue) above the list; slot cards are pressable (pressed tint + ripple, `?android:attr/selectableItemBackground`); slot time is blue; status is a colored pill: Prepared = pale sky bg + muted text (4.62:1), Selected = blue bg + white text (5.59:1), Skipped = pale grey bg + muted text; Posted = green pill ("Posted ✓", dark-green `#17603C` text on `#DFF0E6`, 6.39:1 — the plain success green measured only 4.33:1, so the pill text was darkened); Failed = red pill ("Failed", 5.55:1) with TikTok's full error message on its own line below (new `slot_error` view) so the row never overflows.
- **Add** — grouped into cards (Media / Content / Privacy / Disclosure / Schedule); Video–Pictures is a segmented control (navy pill on the checked side, white otherwise); privacy spinner sits in a bordered input shell with a chevron; section labels are 12sp caps blue; inputs are white with 12dp radius and a blue 1.5dp focus border; checkboxes are blue-tinted, the disclosure switch is navy/sky-tinted. **Audit behavior is UNCHANGED:** "Select privacy…" placeholder, save blocked until a privacy level is picked, toggles default OFF, exact Music Usage Confirmation text, Content Disclosure toggle + checkboxes + branded-content rules, "Posting as: <nickname>", photo/video preview.
- **History** — status is a colored pill (green Posted / red Failed, same tokens as the queue); caption is 15sp bold; "All posts" section label.
- **Settings** — sections grouped into cards (Connection / Credentials / Step 2 / Exact alarms / Audit); Connect + Save = primary, exact alarms = secondary, Disconnect = danger. All copy and IDs unchanged.
- **About** — each topic is a card with a 12sp caps blue label + 14sp body. Copy unchanged.
- **Type scale everywhere:** 24sp bold screen titles / 16sp body / 14sp secondary / 12sp captions; 8dp spacing rhythm; 16dp screen margins; no hardcoded hex in any layout (all colors are tokens); no emoji anywhere.

**What changed (v1.0.9 → v1.1.0, versionCode 11):**
- `res/values/colors.xml`: + `navy_dark`, `success_dark`, button disabled/pressed tokens, 4 pill backgrounds, switch track colors.
- `res/color/` (new): `btn_primary_text`, `btn_secondary_text`, `btn_ghost_text`, `btn_danger_text`, `nav_item_text`, `segmented_text`, `switch_thumb`, `switch_track` (all state lists).
- `res/drawable/` (new/changed): `bg_button` is now the primary selector (was a flat blue shape); + `bg_button_secondary`, `bg_button_ghost`, `bg_button_danger`, `bg_nav_add`, `bg_input`, `bg_segmented`, `bg_segmented_item`, `bg_card_pressable`, `bg_chip_prepared/selected/skipped/posted/failed`, `ic_nav_queue/add/history/settings/about`, `ic_chevron_down`; `hero_bg` radius 24→16dp + faint white edge. `bg_chip` (generic light pill) kept for the quota line + hashtag chips.
- `res/values/themes.xml`: `PostPilotButton` is now the 52dp navy primary (sentence case, state-list text); + `PostPilotButton.Secondary/Ghost/Danger`, `SmallSecondary/SmallDanger/SmallGhost`, `BottomNavButton` (icon + state-list text/tint) + `BottomNavActionButton` (navy pill), `ScreenTitle/SectionTitle/SectionLabel/BodyText/SecondaryText/CaptionText`, `PostPilotInput/CheckBox/RadioButton/Switch`, `SegmentedItem`. Theme wires `editTextStyle`, `checkboxStyle`, `radioButtonStyle`, `switchStyle` to the new styles.
- Layouts: `activity_main`, `screen_queue`, `item_slot` (+ new `slot_error` view), `screen_add`, `item_idea`, `screen_history`, `item_history`, `screen_settings`, `screen_about` — all rewritten as above; **every view ID the Kotlin code uses is preserved** (verified by an ID cross-check: zero missing IDs).
- Kotlin (visual only, 4 files): `MainActivity.updateNav()` (sets `isSelected` per screen); `QueueScreen.bindSlot()` (pill backgrounds/text colors + `slot_error` line + dp helper); `HistoryScreen.bindHistory()` (pill background/text color); `AddPostScreen.buildHashtagChips()` (light pill chips, sentence case). No API, scheduler, token, quota, or audit-logic change. `Compose.kt`, `TikTokApi.kt`, `Model.kt`, `QueueStore.kt`, `SecurePrefs.kt`, `AlarmScheduler.kt`, `PostService.kt`, `Receivers.kt`, `QueueManager.kt`, `PlaneHeroView.kt` untouched.
- Version: `app/build.gradle` AND `app/src/main/AndroidManifest.xml` both 11 / 1.1.0 — note: `build.sh` reads the version from the **manifest** (aapt2 links the manifest directly; the Gradle file is only the Android Studio reference). The first v1.1.0 build still stamped 1.0.9 because only the Gradle file had been bumped; the manifest bump fixed it.
- Docs: `README.md` version line + Design section (button system), `assets/design-tokens.json` updated to the v1.1.0 tokens (button heights/radius/pressed/disabled, chip colors, nav tokens, type scale 24/16/14/12), this report.
- Unchanged: package, minSdk 26 / targetSdk 34, zero third-party dependencies, debug signing key, icon, hero animation, login flow, posting flows, quotas (5+5), alarms/sweeper, audit toggle default OFF.

**Verification:**
- Clean rebuild via `./build.sh`: exit 0 (only the known d8 Kotlin-metadata warnings; one real build error was hit and fixed on the way: `?attr/selectableItemBackground` does not exist in the framework theme — the correct reference is `?android:attr/selectableItemBackground`).
- aapt2 badging: **1.1.0 / versionCode 11**, package `com.zramla717star.postpilot`, sdkVersion 26, targetSdkVersion 34, all 6 permissions present.
- `apksigner verify --verbose`: **Verifies (v2 + v3)**, 1 signer, same debug keystore (SHA-256 `FA:38:07:…:B2:F7:2E`, MD5 `D1:C3:67:…:69:B7`).
- `aapt2 dump resources`: all 20 new drawables + all 14 new/changed styles present in the APK.
- dexdump: `MainActivity`, `QueueScreen`, `HistoryScreen`, `AddPostScreen`, `SettingsScreen`, `PlaneHeroView` all present.
- ID cross-check: every `R.id.*` used in Kotlin exists in the layouts (0 missing). Audit strings intact: "Select privacy…" placeholder (`AddPostScreen.kt:275`), Music Usage Confirmation text, disclosure wiring, `saveBlockedReason`/`effectivePrivacyLevel` still gating Save.
- Contrast (computed): white-on-navy 15.39:1, white-on-blue 5.59:1, muted-on-white 5.44:1, muted-on-pill 4.62:1, posted-pill 6.39:1, failed-pill 5.55:1, danger-on-white 6.54:1 — all ≥ 4.5:1. Disabled text (2.15:1) is intentionally pale; disabled controls are exempt from the text-contrast rule and must look inactive.
- Grep: no hardcoded hex in any layout, no emoji in any layout, no teal `#0D9488` / orange `#EA580C` anywhere, no new dependencies (`dependencies {}` still empty).
- **APK:** `app/build/outputs/apk/debug/app-debug.apk` — **885,142 bytes** (v1.0.9 was 862,606; +22,536 bytes of drawables/styles).
- **No test harness was run:** the v1.0.9 JVM harness lived in `/tmp` and is gone (VM scratch is not durable), and it covered TikTokApi/Model/Compose logic — none of which changed here. The visual layer has no harness; aapt2 link + the ID cross-check + badging are the verification for this version.
- **Pre-delivery checklist (pro-rules.md, adapted to what this VM can check):** no emoji as icons ✓ (vector icons only); consistent 24dp/2dp-stroke icon family ✓; pressed states never shift layout bounds ✓ (selector backgrounds only); semantic tokens everywhere, no per-screen hardcoded colors ✓; tap feedback via ripple + pressed tints ✓; touch targets ≥48dp ✓ (52dp primary, 48dp small/nav); disabled states visually clear + non-interactive ✓; 8dp rhythm + 16dp margins ✓; safe areas: bottom nav is a fixed bar with the scroll content ending in a 24dp Space, so list content is not hidden behind it ✓. **Not verifiable here (no emulator, no phone):** on-device rendering, dark-mode contrast (the app is light-theme only — `Theme.Material.Light`, no night theme is declared, so dark mode does not apply), reduced-motion / largest-text behavior, screen-reader focus order, small-phone/landscape layout. All of those need Ramla's phone — the visual check is explicitly pending.

**To update:** install v1.1.0 over v1.0.9 (same package + same debug key → updates in place; login, Key/Secret and queue survive — no re-login). Then open each screen and check it looks right: Queue (hero, pills), + Add (segmented control, cards, Save disabled until privacy is picked), History, Settings, About, and the bottom nav (icons + navy active item). If anything looks off on the real phone, report it with a screenshot — this VM has no emulator, so the on-phone look is unverified until then.

## v1.0.9 — audit-ready compose screen: nickname, privacy dropdown, interaction toggles, Music Usage Confirmation, Content Disclosure (18 Nov 2026)

**Why:** picture + video test posts both publish (v1.0.8), but the Add-post screen had NONE of the Content Sharing Guidelines' Required UX Implementation, which the Content Posting API audit checks. The audit application form (developers.tiktok.com/application/content-posting-api, read 18 Nov 2026) requires a screen recording covering the TikTok authorization flow, the Export/Post-to-TikTok page flow, the flow after the action is triggered, and the Required UX Implementation — the old compose screen would have failed that recording.

**What changed (v1.0.8 → v1.0.9, versionCode 10):**
- `data/Compose.kt` (new, pure logic, no Android classes): `CreatorInfo` + `parseCreatorInfo()` (nickname, privacy_level_options, comment/duet/stitch disabled flags); `ComposeSettings` (privacy selection, allowComment/allowDuet/allowStitch, disclosureOn/yourBrand/brandedContent — all toggles default OFF); `effectivePrivacyLevel()` (null until a choice is made; SELF_ONLY while unaudited, the chosen level when audited); `unauditedPrivacyWarning()` (exact text: "Audit se pehle sirf Only me chalega — TikTok abhi public post rokta hai"); `saveBlockedReason()` (privacy first, then disclosure-with-no-checkbox, then branded-while-unaudited); `privacyDisplayName()` (Everyone / Friends / Followers / Only me); exact Music Usage Confirmation text and the disclosure/branded notes as constants.
- `data/Model.kt`: QueueItem gains `allowComment`, `allowDuet`, `allowStitch`, `disclosureOn`, `disclosureYourBrand`, `disclosureBranded` (all default false, JSON round-tripped; old items read back as all-false). `privacyLevel` now holds the effective level that will actually be sent, stored at save time.
- `data/TikTokApi.kt`: `postInfo()` (video) and `photoPostInfo()` map the stored toggles — toggle OFF means disable_duet/disable_comment/disable_stitch = true; photo posts offer Allow Comment only (no duet/stitch keys, as before). Both add `brand_content_toggle` (disclosure ON + Branded content) and `brand_organic_toggle` (disclosure ON + Your brand). New pure `resolvePublishPrivacy(savedPrivacy, offered, auditPassed)`: unaudited → SELF_ONLY always; audited → the saved level when it is one of the offered options, else the `selectPrivacyLevel` fallback (covers stale choices and pre-v1.0.9 items). `publishPost()` uses it instead of deriving privacy from scratch. Nothing else in posting changed.
- `ui/AddPostScreen.kt` + `res/layout/screen_add.xml`: "Posting as: \<nickname\>" at the top (fetched via creator_info on a background thread when the screen opens; offline/expired-token/not-logged-in falls back to "Posting as: (could not load — check connection)" and composing still works; privacy options fall back to the standard four levels). Privacy Status Spinner with a "Select privacy…" placeholder and NO default — Save stays disabled until a choice is made. Interaction CheckBoxes all start unchecked; Duet/Stitch hidden for photo posts; any interaction TikTok disabled for the account is forced OFF, its checkbox disabled, with "Turned off for this account by TikTok" next to it. Exact Music Usage Confirmation text shown before saving. Content Disclosure Switch (OFF by default) labelled for content promoting you/a brand/a product/a service, revealing "Your brand" and "Branded content" checkboxes; Save is disabled until one is picked when the switch is ON, branded content shows "Your photo/video will be labelled as a Paid Partnership" + "Your photo/video will also be labelled as Promotional content", and branded content blocks saving while unaudited. Preview: the photo image loaded from its URL (background thread, stale loads never overwrite newer ones) or the video file's name + size + duration (MediaMetadataRetriever). No promotional watermark, logo or branding is added to the preview or the posted content. `MainActivity` passes `SecurePrefs` into the screen.
- Unchanged: posting logic, OAuth/state logic, token storage/rotation, quotas (5+5), alarms/sweeper, design, icon, package, signing key, and the v1.0.5–v1.0.8 payload schemas. No portal work, no credentials, no GitHub push, no browser task.

**Verification:**
- JVM harness (`/tmp/v109-harness`, real `TikTokApi.kt` + `Model.kt` + `Compose.kt`, stub SecurePrefs; a minimal in-harness org.json shim implementing the subset the code uses, since no real org.json jar exists on this VM — noted as a harness limitation, not an app change): **65/65 PASS** — creator_info parsing (full/empty/partial), display names, effective privacy (null unaudited/audited, PUBLIC→SELF_ONLY unaudited, PUBLIC audited), unaudited warning, save-blocked reasons (no privacy, disclosure-no-checkbox, branded-unaudited, branded-audited, privacy-checked-first, branded-without-toggle defensive), exact Music Usage Confirmation + posting-as fallback texts, resolvePublishPrivacy (unaudited force, audited honour, stale-choice fallback, null fallback), selectPrivacyLevel regressions, photo/video payload interaction + brand mapping (OFF→disable_*=true, ON→false, brand toggles), photo regressions (plain-string photo_images, title ≤90, description, auto_add_music, no duet/stitch keys), video plan regression (50,000,123 → 5 chunks), Model JSON round-trip (new fields preserved, old JSON defaults false).
- Clean rebuild via `./build.sh`: exit 0 (only the known d8 Kotlin-metadata warnings). aapt2 badging: **1.0.9 / versionCode 10**, same package, minSdk 26 / targetSdk 34. `apksigner verify --verbose`: Verifies, v2 + v3 true, 1 signer, same debug keystore (SHA-256 `FA:38:07:…:B2:F7:2E`, MD5 `D1:C3:67:…:69:B7`). dexdump confirms `Compose`, `ComposeSettings`, `CreatorInfo` in the APK, `resolvePublishPrivacy` present, "Music Usage Confirmation" string present. Grep: no `postpilot://` in source; no hardcoded key/secret values (only the SharedPreferences key name and OAuth field name, as in prior versions).
- **APK:** `app/build/outputs/apk/debug/app-debug.apk` — **862,606 bytes**.

**To update:** install v1.0.9 over v1.0.8 (login, Key/Secret and queue survive — no re-login). The new fields appear on the + ADD screen. For the audit demo video, record the phone screen showing Connect/authorization, the Add-post screen with nickname + privacy selection + toggles, and the Retry → Posted flow — the demo video itself is a later step; nothing is recorded now. Live confirmation on a real phone is still pending.

## v1.0.8 — video FILE_UPLOAD chunk-size fix: planVideoUpload() per TikTok's 5–64 MB chunk rules (18 Nov 2026)

**Why:** the first video test post (GTA6 clip, scheduled 22:50, 18 Nov 2026) FAILED at 22:51 PKT with `invalid_params — The chunk size is invalid`. The picture post already worked (v1.0.6). Verified against TikTok's own docs — Direct Post reference (https://developers.tiktok.com/docs/en/content-posting-api-reference-direct-post, last updated 27 Oct 2026) and Media Transfer Guide (https://developers.tiktok.com/docs/en/content-posting-api-media-transfer-guide, last updated 4 Aug 2026). The old video-post URL (content-posting-api-reference-video-post) now 404s.

**Rules from those docs:** `chunk_size` is a REQUEST field inside `source_info` of `/v2/post/publish/video/init/` (with `video_size` and `total_chunk_count`); the init response only returns `publish_id` + `upload_url` (valid 1 hour). Each chunk must be at least 5 MB and no greater than 64 MB, EXCEPT the final chunk, which may be larger than `chunk_size` (up to 128 MB) to absorb trailing bytes. Videos under 5 MB are uploaded as a whole, `chunk_size` = the entire file's byte size. Minimum 1 chunk, maximum 1000 chunks, uploaded sequentially. `total_chunk_count = floor(video_size / chunk_size)`; worked example: 50,000,123 bytes, `chunk_size` 10,000,000, `total_chunk_count` 5, final chunk 10,000,123 bytes. Each PUT to the upload URL (whole URL incl. query params) needs Content-Type video/mp4, Content-Length = this chunk's byte size, Content-Range `bytes {first}-{last}/{total}`; expect 206 per non-final chunk, 201 when all parts are uploaded; 400 = malformed headers / Content-Length mismatch, 416 = Content-Range wrong.

**Root cause:** the app uploaded video in fixed 1 MiB (1,048,576-byte) chunks — below the 5 MB minimum — so TikTok rejected it as invalid_param "The chunk size is invalid".

**What changed (v1.0.7 → v1.0.8, versionCode 9):**
- `TikTokApi.kt`: new `VideoChunk` / `VideoUploadPlan` types and pure `planVideoUpload(videoSize)` — a file up to one 10,000,000-byte chunk goes as a SINGLE whole-file chunk (`chunk_size` = file size, also the rule for videos under 5 MB); larger files use 10,000,000-byte chunks, `total_chunk_count = floor(size / 10,000,000)`, the final chunk absorbing the remainder (a file in (10 MB, 20 MB] is one chunk holding the whole file). New public `buildVideoInitPayload()` (init fields without sending, like `buildPhotoInitPayload()`); `initVideo()` now posts that payload. `uploadVideoFile()` rewritten: iterates the plan's chunks, streams each chunk from disk in 256 KiB slices (a 64 MB single chunk never sits in memory), one PUT per chunk with exact Content-Length (via `setFixedLengthStreamingMode`) and Content-Range; 206/201 expected, any non-2xx aborts. It accepts an injectable connection opener (default = real `openConnection`) so the JVM harness can drive the exact loop against a recording fake connection. Old `VIDEO_CHUNK_SIZE` (1 MiB) constant removed; no other references existed.
- `~/workspace/postpilot/tiktok_api.py` (web mirror, not live anywhere): same fix — new `plan_video_upload()`, `init_video()` and `upload_video_file()` use it. One leftover line from the old loop (`offset += len(chunk)`) was caught by the web suite and removed.
- **Boundary note:** the brief's first draft said "≤64 MB = single chunk", but that contradicts its own acceptance case (50,000,123 bytes → 5 chunks, the docs' worked example). The plan therefore uses the chunk size itself (10,000,000) as the single-vs-multi boundary, which satisfies every acceptance case and the docs example. A single chunk of up to 64 MB would also be legal per TikTok, but the init fields then match the documented example.
- Unchanged: v1.0.5 photo payload schema, v1.0.6 SELF_ONLY-while-unaudited rule + auditPassed toggle, v1.0.7 `auto_add_music` on photos, privacy_level always sent, error display, Retry button, sweeper, OAuth/state logic, token storage/rotation, quotas (5+5), alarms, design, icon, package, signing key. No portal work, no credentials, no GitHub push, no browser task.

**Verification:**
- JVM harness (`/tmp/v108-harness`, real `TikTokApi.kt` + `Model.kt`): **52/52 PASS** — plan math (4,194,304 → 1 chunk, chunk_size 4,194,304, range bytes 0-4194303/4194304; 6 MB → 1 chunk; 50,000,123 → 5 chunks [10,000,000 ×4, 10,000,123], ranges bytes 0-9999999/50000123 … bytes 40000000-50000122/50000123; 100,000,000 → 10 chunks all 10,000,000; 104,857,600 → 10 chunks, final 14,857,600; remainder cases; 17-size sweep invariants — no chunk except a single-chunk whole upload < 5 MB or > 64 MB, final ≤ 128 MB, total = floor(size/chunk_size), ranges contiguous, sum = size, ≤ 1000 chunks); init payload fields for 50,000,123 and 4,194,304; real `uploadVideoFile()` loop against a recording fake connection (100,000 bytes → 1 PUT; 25,000,123 bytes → 2 PUTs with exact ranges/Lengths/Content-Type and byte sums); v1.0.5/v1.0.6/v1.0.7 regressions (photo auto_add_music, title ≤90, plain-string photo_images, SELF_ONLY selection).
- Web mirror: **41/41 checks** (`/tmp/v108-web-test.py` — same plan cases, init payload capture, real PUTs against a local Python server with 206/201 responses) and the existing suite `scripts/test_live_api.py` still **17/17 PASS**.
- **Harness caveat (environment, not the app):** a live-PUT test against a local server is impossible from Kotlin in this VM — the sandbox blocks Java loopback TCP (a minimal Java PUT client gets responseCode -1 against both a Java and a Python server, on 127.0.0.1 and on 198.19.0.2) and all inbound TCP (even curl cannot reach a running local Python server). Hence the injectable-connection approach above; the socket transport itself is the JDK's HttpURLConnection, and the identical algorithm/headers are proven live by the Python mirror's real-PUT test.
- Clean rebuild via `./build.sh`: exit 0 (only the known d8 Kotlin-metadata warnings). aapt2 badging: **1.0.8 / versionCode 9**, same package, minSdk 26 / targetSdk 34. `apksigner verify --verbose`: Verifies, v2 + v3 true, 1 signer, same debug keystore (SHA-256 `FA:38:07:…:B2:F7:2E`, MD5 `D1:C3:67:…:69:B7`). dexdump confirms `planVideoUpload` / `buildVideoInitPayload` in the APK; `image_url` absent (0 hits). Grep: no `postpilot://` in source; no hardcoded key/secret/redirect.
- **APK:** `app/build/outputs/apk/debug/app-debug.apk` — **850,317 bytes**.

**To retry:** install v1.0.8 over v1.0.7 (login, Key/Secret and queue survive — no re-login), tap **Retry** on the same failed GTA6 video post (do NOT delete and re-add it). The video uploads in the corrected chunks; then check her TikTok profile — the video post will be private (SELF_ONLY) until the audit passes. Live confirmation on a real phone is still pending.

## v1.0.7 — automatic music on photo posts: auto_add_music in photo post_info (18 Nov 2026)

**Why:** the first real picture test post published successfully
(18 Nov 2026 ~22:29 PKT, v1.0.6, SELF_ONLY, private account) but
Ramla noticed it has no song. TikTok's photo-post reference lists
`auto_add_music` (boolean, default false) in post_info — our
`photoPostInfo()` never set it, so TikTok added no music.

**What changed (v1.0.6 → v1.0.7, versionCode 8):**
- `TikTokApi.photoPostInfo()` now sets `auto_add_music: true`
  (photo posts only). The video init path (`postInfo()` /
  `initVideo()`) is untouched.
- Honest limit, in the docs and in the app's README: the API
  cannot pick a specific song for a photo post — there is no
  `music_id` in the photo schema. When `auto_add_music` is true,
  **TikTok chooses the music itself**. No song-picker was invented.
- Unchanged: v1.0.5 photo payload schema (plain-string
  photo_images, title ≤90 + description, no duet/stitch on photo,
  `is_aigc` true), v1.0.6 SELF_ONLY-while-unaudited rule with the
  auditPassed toggle, privacy_level always sent, error display,
  Retry button, sweeper, OAuth/state logic, token storage/rotation,
  quotas (5+5), alarms, design, icon, package, signing key. No
  portal work, no credentials, no GitHub push, no browser task.

**Verification:**
- Harness (real `TikTokApi.kt` + `Model.kt` on the JVM, stub
  SecurePrefs, real org.json jar at /tmp/json.jar; harness in
  /tmp/v107-harness): **18/18 PASS** — photo post_info carries
  `"auto_add_music": true`; plain-string photo_images; title 81
  chars, cut at a word boundary; description = full caption +
  hashtags; no disable_duet/disable_stitch; disable_comment kept;
  privacy_level SELF_ONLY; is_aigc true; DIRECT_POST; PHOTO; short
  caption and 3-photo cases still carry auto_add_music; unaudited
  + [PUBLIC, SELF_ONLY] → SELF_ONLY; audited + incl PUBLIC →
  PUBLIC_TO_EVERYONE. Note: the earlier harness run first failed
  only because android.jar's org.json classes are stubs — the real
  jar (/tmp/json.jar) is required on the compile/run classpath.
- Clean rebuild via `./build.sh`: exit 0 (only the known d8
  Kotlin-metadata warnings).
- aapt2 badging: **1.0.7 / versionCode 8**, same package,
  minSdk 26 / targetSdk 34.
- `apksigner verify --verbose`: Verifies, v2 + v3 true, 1 signer,
  same debug keystore (SHA-256 FA:38:07:…:B2:F7:2E,
  MD5 D1:C3:67:…:69:B7).
- Grep: no `postpilot://` in source; no hardcoded key/secret
  values. dexdump: `auto_add_music` present in the APK dex,
  `image_url` absent (0).
- Docs updated: README.md (version line + v1.0.7 note) and this
  BUILD_REPORT.md.

**Next steps for the user:** install v1.0.7 over v1.0.6 (login,
Key/Secret and queue survive — no re-login). The already-published
test post will NOT gain music retroactively — music applies to the
NEXT photo post. To hear it, queue a new picture post (or re-add
the same photo as a new post); the old post stays silent, and a
song can be added to it manually inside the TikTok app if wanted.
Live confirmation on a real phone is still pending.

## v1.0.6 — force SELF_ONLY while unaudited: persisted auditPassed flag, Settings toggle (18 Nov 2026)

**Why:** the v1.0.5 retry (~21:53 PKT, 18 Nov 2026) got past
`invalid_params` but TikTok blocked the init with
`unaudited_client_can_only_post_to_private_accounts` (403) — even
after Ramla set her TikTok account to private and retried. TikTok's
Content Sharing Guidelines impose TWO rules on unaudited clients:
(1) the account must be private at posting time, (2) the post must
be `SELF_ONLY`. The app satisfied neither reliably: `publishPost()`
preferred `PUBLIC_TO_EVERYONE` whenever creator_info offered it
(TikTok offers it even to unaudited clients) and fell back to the
first offered level otherwise (arbitrary order — could be
`FOLLOWER_OF_CREATOR`). Either violates rule (2) and TikTok blocks
the init with exactly this error. That is the prime suspect (the
account-privacy side is being verified separately with the user).

**What changed (v1.0.5 → v1.0.6, versionCode 7):**
- `SecurePrefs.auditPassed` (new, persisted plain boolean, default
  false): whether TikTok has passed the Content Posting API audit
  for this app. NOT a secret — stored as a normal SharedPreferences
  boolean.
- `TikTokApi.selectPrivacyLevel(offered, auditPassed)` (new
  signature): when `auditPassed` is false it returns `SELF_ONLY`
  unconditionally, ignoring creator_info options entirely. When
  true, the previous rule applies (prefer `PUBLIC_TO_EVERYONE` if
  offered, else first offered, else `SELF_ONLY`). `publishPost()`
  passes `prefs.auditPassed`.
- Settings screen: new "TikTok audit (public posts)" section with
  a checkbox "TikTok audit passed — allow public posts" (default
  OFF) and a note to keep it OFF until TikTok approves the audit.
  The checkbox state is synced in `refresh()` and saved on change.
- Unchanged: photo payload schema (plain-string photo_images,
  title ≤90 + description, no duet/stitch on photo, `is_aigc`
  true), privacy_level always sent, full TikTok error message on
  Queue/History, Retry button, sweeper, OAuth/state logic, token
  storage/rotation, quotas (5+5), alarms, design, icon, package,
  signing key. Video path untouched. No portal work, no
  credentials, no GitHub push, no browser task.

**Verification:**
- Harness (real `TikTokApi.kt` + `Model.kt` on the JVM, stub
  SecurePrefs, real org.json jar; harness in `/tmp/v106-harness`):
  **15/15 PASS** — unaudited + [PUBLIC, SELF_ONLY] → SELF_ONLY;
  unaudited + [FOLLOWER_OF_CREATOR, SELF_ONLY] → SELF_ONLY;
  unaudited + empty → SELF_ONLY; audited + incl PUBLIC →
  PUBLIC_TO_EVERYONE; audited + [SELF_ONLY] → SELF_ONLY; audited +
  empty → SELF_ONLY; audited + [FOLLOWER_OF_CREATOR] →
  FOLLOWER_OF_CREATOR; auditPassed defaults false, set/get
  round-trips; v1.0.5 photo-payload regressions still pass
  (plain-string photo_images, title ≤90, privacy_level SELF_ONLY,
  no duet/stitch). Note: the stub mirrors the real
  SharedPreferences boolean; on-device persistence uses the same
  getBoolean/putBoolean API.
- Clean rebuild via `./build.sh`: exit 0 (only the known d8
  Kotlin-metadata warnings).
- aapt2 badging: **1.0.6 / versionCode 7**, same package,
  minSdk 26 / targetSdk 34.
- `apksigner verify --verbose`: Verifies, v2 + v3 true, 1 signer,
  same debug keystore (SHA-256 `FA:38:07:…:B2:F7:2E`, MD5
  `D1:C3:67:…:69:B7`).
- Grep: no `postpilot://` in source; no hardcoded key/secret
  values.
- APK: `app/build/outputs/apk/debug/app-debug.apk`, 846,219 bytes.

**Next steps for the user:** install v1.0.6 over v1.0.5 (same
package + same debug key → updates in place; login, Key/Secret
and queue survive, no re-login). Leave the new audit toggle OFF.
Make sure the TikTok account is private. Tap **Retry** on the
same failed post. Then check her TikTok profile — the post will be
private (SELF_ONLY). Not verified on a real phone: whether the
retry actually publishes still needs her phone; if it fails again,
the Queue card shows TikTok's actual message.

## v1.0.5 — photo payload fixed to TikTok's photo-post reference: photo_images as plain strings, title ≤90 with full text in description, no duet/stitch keys, is_aigc true (18 Nov 2026)

**Why:** the v1.0.4 retry (~21:44 PKT, 18 Nov 2026) failed AGAIN
with `invalid_params` — but v1.0.4's error-message display worked:
TikTok's message was "The request parameter type is incorrect".
Reading TikTok's official photo-post reference
(developers.tiktok.com, photo-post page, last updated 27 Oct 2026)
showed our payload violated it in three ways: (1)
`source_info.photo_images` must be `list<string>` — we sent an
array of objects `[{"image_url": "..."}]` (wrong element type — the
"parameter type is incorrect" message, almost word for word);
(2) photo `post_info.title` max is **90 UTF-16 runes** — we sent
the whole caption + hashtags (the test caption alone is ~160 chars);
(3) the photo `post_info` schema lists only title, description,
privacy_level, disable_comment, auto_add_music,
brand_content_toggle, brand_organic_toggle — we also sent
`disable_duet` and `disable_stitch`, which are not in the photo
schema. The v1.0.4 privacy_level hypothesis was wrong as the sole
cause (the level WAS sent as SELF_ONLY in the retry and it still
failed) — the type/length/schema violations were the real cause.

**What changed (v1.0.4 → v1.0.5, versionCode 6):**
- `TikTokApi.buildPhotoInitPayload()` (new, public for the harness):
  builds the content/init payload WITHOUT sending it; `initPhoto()`
  now just posts it. `photo_images` is a `JSONArray` of plain URL
  strings. Top-level `is_aigc: true` (the photos are AI-generated).
- `TikTokApi.photoPostInfo()` (new, photo-only): `title` =
  caption + hashtags truncated to 90 chars at a word boundary
  (`truncateAtWordBoundary()`, new public pure function — never
  splits a word or a surrogate pair); `description` = the FULL
  caption + hashtags (max 4000); `privacy_level` always present;
  only `disable_comment` (false) — NO `disable_duet` /
  `disable_stitch`.
- `TikTokApi.postInfo()` (video) is UNCHANGED — video posts still
  send title up to 2200 chars with disable_duet/disable_stitch.
- Web mirror `~/workspace/postpilot/tiktok_api.py` fixed the same
  way: `_post_info(..., photo=True)` for `init_photo()`
  (title ≤90 at a word boundary, description = full text,
  no duet/stitch keys), `photo_images` as plain strings,
  `is_aigc: True` top-level; `_post_info` also defaults
  privacy_level to SELF_ONLY when None (mirrors the Android
  never-omit rule). The web code is not live anywhere; the fix
  keeps the reference matching.
- **Kept from v1.0.4 (no regression):** privacy_level ALWAYS sent
  (SELF_ONLY fallback when creator_info returns no options),
  TikTok's full error message on Queue/History, Retry button on
  failed cards, sweeper behaviour. Unchanged: redirect URI
  `https://zramla717star.github.io/postpilot/`, scopes, OAuth/state
  logic, token storage (AndroidKeyStore AES-256-GCM), refresh
  rotation (2h/180d), queue quotas (5+5), scheduling alarms,
  design tokens, hero, icon, package name, signing key.
- **Verified this build:** JVM harness of the REAL `TikTokApi.kt`
  + REAL `Model.kt` (stub SecurePrefs only, same public members;
  real org.json jar) — **27/27 PASS** on the exact failed test
  post (caption + hashtags + test-photo URL): photo_images is a
  JSON array of plain strings (no objects); title 81 chars, cut at
  a word boundary ("…the only time a foreign force"); description
  holds the full caption + hashtags; no disable_duet/disable_stitch
  keys; disable_comment kept; privacy_level SELF_ONLY present;
  is_aigc true; post_mode DIRECT_POST; media_type PHOTO;
  short-caption / no-space / 3-photo cases; selectPrivacyLevel
  fallback re-checked. Web mirror checked by a mocked
  `_post_json` capture — **15/15 PASS**, incl. video path
  unchanged (keeps duet/stitch, full-length title, no
  description). Existing web suite `scripts/test_live_api.py`
  still **17/17 PASS**. Clean rebuild (`./build.sh`) exit 0 →
  `app-debug.apk` (**846,220 bytes**); `aapt2 dump badging`
  package `com.zramla717star.postpilot`, versionCode 6,
  versionName 1.0.5; `apksigner verify --verbose` **Verifies
  (v2 + v3)**, 1 signer, same debug keystore (SHA-256
  `FA:38:07:…:B2:F7:2E`, MD5 `D1:C3:67:…:69:B7`); dexdump
  confirms `buildPhotoInitPayload`, `photoPostInfo`,
  `selectPrivacyLevel`, `truncateAtWordBoundary` in the APK;
  `image_url` string absent from the dex; no `postpilot://` and
  no hardcoded key/secret/redirect in source (grep-checked).
  Known d8 Kotlin-metadata warnings only (same as before).
- **Not verified on a real phone:** install/open and whether the
  retried post actually publishes — that needs Ramla's phone. The
  fix matches TikTok's own reference field-for-field, but live
  confirmation is still pending; if the retry fails again, the
  Queue card will show TikTok's actual message.

## v1.0.4 — photo post fix: privacy_level is never omitted + TikTok's error message shown + Retry button (18 Nov 2026)

**Why:** live OAuth works (v1.0.3), but the FIRST real picture post
(Selected, 21:22 PKT, 18 Nov 2026) was rejected by TikTok's
content/init call with `invalid_params`, shown on the Queue card as
"Failed: invalid_params" with no further detail. TikTok's own docs
say `invalid_param` 400 means "check error message for details",
and a known cause (Postiz issue #1220) is a missing `privacy_level`
in post_info — TikTok returns invalid_params when privacy_level is
required but absent.

**Investigation (read the code):** `TikTokApi.publishPost()` chose
the privacy level as PUBLIC_TO_EVERYONE if offered, else
offered[0], else **null** — and `postInfo()` OMITTED the
`privacy_level` key entirely when it was null. That happened
exactly when creator_info/query returned no
`privacy_level_options` at all, which is the expected shape for an
unaudited client. So the first post went out with no privacy_level
— the prime suspect for the `invalid_params` rejection. A second
gap: the app already received TikTok's `error.message` but stored
only the code, so nobody could see what TikTok actually complained
about.

**What changed (v1.0.3 → v1.0.4, versionCode 5):**
- `TikTokApi.selectPrivacyLevel(offered)` (new pure function):
  PUBLIC_TO_EVERYONE if offered, else offered[0], else
  **SELF_ONLY** — privacy_level is now NEVER omitted. `postInfo()`,
  `initVideo()` and `initPhoto()` take a non-null level and always
  send the key. (Unaudited clients can only post private anyway, so
  SELF_ONLY is the correct default.)
- `TikTokApiError` now keeps the message as `detail` (in addition
  to `code`); `QueueItem` gains a persisted `errorMessage` field
  (truncated to 200 chars, backward compatible — v1.0.3 items
  without the key read as null). `PostService` stores TikTok's
  message with every FAILED item. The Queue card now shows
  "Failed: invalid_params — <TikTok's message>" and History shows
  "Error: <code> — <message>". No token, code, key or secret is
  ever stored or displayed — only TikTok's error text.
- Failed posts are retryable: a **Retry** button appears on a
  failed Queue card. It clears the error, resets the transient
  retry counter and schedules an immediate attempt through the
  normal posting service (selection stays SELECTED).
- **Sweeper check (verified, no new path added):** the existing
  15-minute sweeper (`SweeperReceiver`) already picks up any due
  SELECTED post whose state is not POSTED/PUBLISHING — FAILED
  included — so a failed Selected post is ALSO retried
  automatically within ~15 minutes. The Retry button is only the
  manual "retry now" affordance, not a second scheduler.
- **Unchanged:** redirect URI
  `https://zramla717star.github.io/postpilot/`, scopes, OAuth/state
  logic, token storage (AndroidKeyStore AES-256-GCM), refresh
  rotation (2h/180d), queue quotas (5+5), scheduling alarms,
  design tokens, hero, icon, package name, signing key.
- **Verified this build:** JVM harness of the REAL `TikTokApi.kt`
  + REAL `Model.kt` (stub SecurePrefs only, same public members) —
  **15/15 PASS**, incl. empty options → SELF_ONLY, [SELF_ONLY] →
  SELF_ONLY, options incl. PUBLIC_TO_EVERYONE → PUBLIC_TO_EVERYONE,
  first-offered fallback, post_info carrying privacy_level=SELF_ONLY
  (via reflection), QueueItem round-trip keeping errorCode +
  errorMessage, v1.0.3 item without errorMessage reading null.
  Clean rebuild (`./build.sh`) exit 0 → `app-debug.apk`
  (**846,222 bytes**); `aapt2 dump badging` package
  `com.zramla717star.postpilot`, versionCode 5, versionName 1.0.4;
  `apksigner verify --verbose` **Verifies (v2 + v3)**, 1 signer,
  same debug keystore (SHA-256 `FA:38:07:…:B2:F7:2E`, MD5
  `D1:C3:67:…:69:B7`); dexdump confirms `selectPrivacyLevel`,
  `errorMessage`, `retry` in the APK; no `postpilot://` and no
  hardcoded key/secret/redirect in source (grep-checked). Known d8
  Kotlin-metadata warnings only (same as before).
- **Note:** the sweeper retries a failed Selected post every ~15
  minutes until it succeeds, so a permanently-failing post would
  keep retrying — pre-existing behaviour (the sweeper already
  included FAILED items in v1.0.0–v1.0.3), not changed here.

## v1.0.3 — login state handling fixed: no wipe on failure, re-tap reuses the pending login (18 Nov 2026)

**Why:** the live login failed TWICE on Ramla's phone with the same
toast "Code expired or did not match". Attempt 2 used a FRESH code
and a FRESH state, pasted ~3 minutes after tapping Connect TikTok,
so true 10-minute expiry was ruled out — and the toast comes from
the state-check branch, so the exchange was never attempted.

**Investigation (read the code, tested the real functions):**
- The state path itself is correct as written: Connect generates a
  random state and stores it durably (encrypted SharedPreferences)
  WITH its timestamp; `extractCodeAndState` parses the full link
  correctly; the constant-time compare is correct. A JVM harness
  running the REAL `TikTokApi.kt` (9/9 pass) proved the happy path
  works — a fresh link pasted 3 minutes later passes the check.
- The same harness proved TWO design flaws that produce exactly
  this symptom:
  1. `MainActivity.exchangePastedCode` called
     `prefs.clearOAuthState()` BEFORE the check
     (`MainActivity.kt:138`). One failed attempt destroyed the
     pending login, so every retry with the right link failed too.
  2. `SettingsScreen`'s Connect handler generated a NEW state on
     EVERY tap (`SettingsScreen.kt:67-69`), silently invalidating
     the link from the previous tap. The evening's timeline shows
     several Connect taps; pasting an older tap's link then fails
     the state check — with the same toast. The single toast also
     conflated expiry vs mismatch, so nobody could tell which it
     was.

**What changed (v1.0.2 → v1.0.3, versionCode 4):**
- `MainActivity.exchangePastedCode`: the stored state is NO LONGER
  wiped before the check. It is cleared only when the login
  succeeds (single-use, consumed) or when it has expired. A
  mismatch keeps the pending login, so pasting its link still
  works; a network failure during exchange also keeps it, so the
  same link can be retried. The two failures now get different
  toasts: expired (over 10 minutes) vs "that link does not match
  the current login — it may be from an older Connect tap".
- `SettingsScreen` Connect handler: tapping Connect TikTok while a
  login is still pending and unexpired REUSES that state and
  reopens the same login link — a second tap can no longer kill
  the first link. A fresh state is made only when none is pending
  or the pending one has expired.
- `SettingsScreen.refresh()`: when a login is pending, the detail
  line shows "Login link pending — valid until about …" so the
  user can see which link is current and how long it lives.
- **Unchanged:** redirect URI
  `https://zramla717star.github.io/postpilot/`, scopes, single-use
  state with 10-minute expiry and constant-time compare,
  URL-decoding + full-link paste, token storage (AndroidKeyStore
  AES-256-GCM), refresh rotation (2h/180d), queue, posting,
  scheduling, design, icon.
- **Verified this build:** JVM harness of the REAL `TikTokApi.kt`
  plus the fixed check/reuse logic mirrored verbatim —
  **13/13 PASS**, incl. happy path at +3min, double-tap reusing the
  pending state (first link still passes), failed attempt NOT
  wiping the state (correct retry passes), 11-minute-old link
  reported as expired (distinct from mismatch), re-tap after
  expiry making a fresh state, full-link paste still parsing and
  decoding. Clean rebuild from scratch
  (`rm -rf app/build && ./build.sh`) exit 0 → `app-debug.apk`
  (846,220 bytes); `aapt2 dump badging` package
  `com.zramla717star.postpilot`, versionCode 4, versionName 1.0.3,
  sdkVersion 26, targetSdkVersion 34; `apksigner verify --verbose`
  **Verifies (v2 + v3)**, 1 signer, same debug keystore (SHA-256
  `FA:38:07:…:B2:F7:2E`, MD5 `D1:C3:67:…:69:B7`); no custom-scheme
  `postpilot://` left in source (grep-checked). Known d8
  Kotlin-metadata warnings only (same as before).

## v1.0.2 — code-paste login fixed: URL-decoding + full-link paste (18 Nov 2026)

**Why:** the first live login on Ramla's phone failed with the app's
own toast "Code expired or did not match". The code was only ~6
minutes old, so true expiry was unlikely. Root cause, verified in
the code: the authorization code in TikTok's redirect URL is
URL-encoded (the live code contained `%2A` and `%21`, i.e. literal
`*` and `!`), and v1.0.1's `exchangePastedCode` only did
`code.trim()` — no decoding — while `TikTokApi.postForm` then
`URLEncoder.encode`s the code again on send. So TikTok received
`%252A` (double-encoded) instead of `*` and rejected the code as a
mismatch. (Note: the toast shown comes from the state-check branch,
so a stale/mismatched state from the slow paste cannot be fully
ruled out either — v1.0.2 also decodes the pasted state before
comparing it, and the faster full-link paste leaves more of the
10-minute window.)

**What changed (v1.0.1 → v1.0.2, versionCode 3):**
- `TikTokApi.safeUrlDecode(value)` (new): decodes a pasted value
  once with `URLDecoder` (UTF-8), trims whitespace, only decodes
  when a `%` is present (an already-decoded value with a literal
  `+` is never corrupted), and falls back to the raw value if
  decoding throws.
- `TikTokApi.extractCodeAndState(codeField, stateField)` (new):
  if either field contains a full redirect URL
  (`https://.../?code=...&scopes=...&state=...`), code and state
  are parsed out of its query string (each value URL-decoded);
  otherwise each field is decoded on its own. Returns the decoded
  (code, state) pair.
- `MainActivity.exchangePastedCode` normalizes through
  `extractCodeAndState` first — blank check, constant-time state
  compare and the token exchange all use the decoded values.
- `SettingsScreen` paste handler normalizes the same way and writes
  the split values back into both Step 2 fields, so the user sees
  the code and state filled in. Step 2 help text, the Connect toast
  and the ready-to-connect hint now say the whole link can be pasted
  in the first box.
- **Unchanged:** redirect URI
  `https://zramla717star.github.io/postpilot/`, scopes, single-use
  state with 10-minute expiry and constant-time compare, token
  storage (AndroidKeyStore AES-256-GCM), refresh rotation
  (2h/180d), queue, posting, scheduling, design, icon.
- **Verified this build:** unit test of the REAL new functions
  (compiled `TikTokApi.kt` + harness, `/tmp/TestDecode.kt`) —
  **15/15 PASS**, incl. `xxx%2Av%216408.u1` → `xxx*v!6408.u1`,
  full URL pasted in either field, separate encoded/plain values,
  literal `+` kept, bad `%` falling back without a crash. Clean
  rebuild from scratch (`rm -rf app/build && ./build.sh`) exit 0 →
  `app-debug.apk` (846,221 bytes); `aapt2 dump badging` package
  `com.zramla717star.postpilot`, versionCode 3, versionName 1.0.2,
  sdkVersion 26, targetSdkVersion 34; `apksigner verify --verbose`
  **Verifies (v2 + v3)**, 1 signer, same debug keystore (SHA-256
  `FA:38:07:…:B2:F7:2E`, MD5 `D1:C3:67:…:69:B7`); no custom-scheme
  `postpilot://` left in source (grep-checked). Known d8
  Kotlin-metadata warnings only (same as before).

## v1.0.1 — login changed to web redirect + manual code paste (18 Nov 2026)

**Why:** adding Android to the TikTok developer portal is blocked —
the form requires a Google Play Store URL (the app is not published)
and an https App Link redirect, while v1.0.0 used the custom scheme
`postpilot://auth/callback`, which the form rejects. Nothing was
saved in the portal; the TikTok app is still Live, Web only.

**What changed (v1.0.0 → v1.0.1, versionCode 2):**
- `TikTokApi.REDIRECT_URI` is now the registered Web URI
  `https://zramla717star.github.io/postpilot/` (was
  `postpilot://auth/callback`). Authorize opens in the browser.
- Settings has a new **Step 2 — paste the code from TikTok** section:
  Authorization code + State fields and a **Connect with pasted
  code** button. Exchange is one-time; the state is single-use,
  10-minute expiry, constant-time compare — the same flow as the web
  app's `/auth/callback` manual form (`~/workspace/postpilot/app.py`).
- The `postpilot://auth/callback` deep-link intent filter is removed
  from the manifest; `MainActivity.handleAuthIntent`/`onNewIntent`
  are gone, replaced by `exchangePastedCode(code, state)`.
- About/Settings copy now says no TikTok portal change is needed.
- **Unchanged:** queue (5 video + 5 picture/day, Prepared/Selected/
  Skipped), posting flows, scheduling (AlarmManager + sweeper +
  BOOT_COMPLETED), design tokens, 3D paper-plane hero, icon.
- **Verified this build:** clean rebuild from scratch exit 0 →
  `app-debug.apk` (846,220 bytes); `aapt2 dump badging` package
  `com.zramla717star.postpilot`, versionCode 2, versionName 1.0.1,
  sdkVersion 26, targetSdkVersion 34, launchable `ui.MainActivity`;
  `apksigner verify` **Verifies (v2 + v3)**, 1 signer; `dexdump`
  1,130 classes incl. `exchangePastedCode`; same debug keystore
  (SHA-256 `FA:38:07:…:B2:F7:2E`, MD5 `D1:C3:67:…:69:B7`);
  no hardcoded key/secret/redirect in source (grep-checked).

## v1.0.0 — what was built

Full phone-local Kotlin Android app in `~/workspace/postpilot-android/`
(package `com.zramla717star.postpilot`, minSdk 26, targetSdk 34,
version 1.0.0, **zero third-party dependencies** — framework Views +
Kotlin stdlib only).

- **Screens:** Queue (5 video + 5 picture slots, Prepared/Selected/
  Skipped, tap to cycle), Add post (video picker / photo URLs +
  caption + hashtags + date/time + caption-idea helper), Settings
  (Client Key/Secret, Connect TikTok, status + token expiry, exact-
  alarm shortcut), History (publish ID with copy, TikTok status,
  SELF_ONLY privacy note), About (known limits).
- **TikTok API** (`data/TikTokApi.kt`, mirrors `~/workspace/postpilot/
  tiktok_api.py`): OAuth authorize + code exchange, refresh rotation
  (2 h access / 180 d refresh, new refresh token on every refresh, old
  discarded at once), creator_info/query before every post, video
  Direct Post FILE_UPLOAD chunked PUT, photo PULL_FROM_URL with
  verified-domain validation, status polling up to ~9 min, one retry
  on transient failure then Failed with error code.
- **Storage:** tokens in AndroidKeyStore AES-256-GCM + private
  SharedPreferences; queue in app-private JSON store.
- **Scheduling:** AlarmManager exact alarms + 15-min sweeper +
  BOOT_COMPLETED reschedule (replaces WorkManager).
- **Design:** tokens in `assets/design-tokens.json` (navy `#0b2545` /
  blue `#1b6ca8`); 3D-style animated paper-plane hero on the Queue
  screen (`PlaneHeroView.kt` — two-tone faces, ground shadow, motion
  trail, bob + drift); icon from `icon_clean_white.png`, adaptive +
  legacy mipmaps.
- **Build:** `build.sh` (aapt2 → kotlinc → d8 → zipalign → apksigner),
  plus Gradle files as the Android Studio reference.

## What was verified (just now, on this VM)

- **Clean rebuild from scratch: exit 0**, `./build.sh` →
  `app/build/outputs/apk/debug/app-debug.apk` (842,125 bytes).
- `aapt2 dump badging`: package `com.zramla717star.postpilot`,
  versionCode 1, versionName 1.0.0, sdkVersion 26, targetSdkVersion
  34, launchable `ui.MainActivity`, all 6 permissions present,
  label "PostPilot Scheduler". No stray implied permissions.
- `apksigner verify --verbose`: **Verifies** (v2 + v3 schemes),
  1 signer, exit 0. Debug keystore SHA-256:
  `FA:38:07:A6:44:35:20:97:7E:4E:05:D6:4B:38:9B:60:A3:98:CD:1E:97:23:22:9C:92:16:42:78:4D:B2:F7:2E`
- `dexdump`: 1,128 classes; every app class present (MainActivity,
  QueueManager, Queue/Add/History/Settings screens, PlaneHeroView,
  TikTokApi, SecurePrefs, QueueStore, AlarmScheduler, PostService,
  PostReceiver, BootReceiver, SweeperReceiver).
- **Icon corners checked pixel by pixel:** adaptive foreground corners
  transparent `(0,0,0,0)`; legacy mipmaps white `(255,255,255,255)`.
  **No black corners anywhere.**
- No hardcoded Client Key/Secret/redirect in source (grep-checked);
  credentials enter only through the Settings screen.

## Known build notes (not errors)

- **Gradle daemon cannot run on this VM** (sandbox intercepts Java
  loopback TCP — proven by socket tests; daemon starts but the client
  never reaches it). That is why the build is manual (`build.sh`).
  On a normal machine / in Android Studio, Gradle works.
- d8 prints ~34 "Unexpected error during rewriting of Kotlin
  metadata" warnings (R8 in build-tools 34.0.0 predates Kotlin
  2.0.20). The dex is produced and verified — warnings only.

## What was NOT verified (needs a real phone)

- Installing the APK on Ramla's OnePlus and opening it (no device
  here, no emulator).
- A real post — the TikTok OAuth round-trip itself already succeeded
  live on her phone with v1.0.3 (18 Nov 2026, "TikTok connected").

## What still needs the user (Ramla)

1. **Install the new APK** (v1.0.4 — install over v1.0.3;
   same package, same debug key, so it updates in place) from
   `app/build/outputs/apk/debug/app-debug.apk` on her phone.
   Login, Key/Secret and the queue survive the update — nothing
   needs re-entering.
2. **Nothing to do in the TikTok portal.** No Android platform, no
   Play Store URL, no App Link, no re-review — login uses the
   already-registered Web redirect URI.
3. **Settings screen:** already connected from the v1.0.3 login —
   do NOT tap Connect TikTok again, do NOT re-enter Key/Secret.
4. **Retry the failed picture post:** on the Queue card tap the new
   **Retry** button (the failed post is still Selected with its
   21:22 time). It posts within about a minute with privacy_level
   SELF_ONLY this time. If she prefers not to tap anything, the
   15-minute sweeper retries it on its own. Then check it in the
   TikTok app: the first post will be **private (SELF_ONLY)** until
   TikTok's content audit passes — that is expected, not a bug.
   History shows the publish ID, status and privacy.
5. **Then do the 1 video test** (same flow: + Add → video, a few
   minutes ahead, Selected). After both pass, use the daily queue:
   5 videos + 5 picture posts, Selected only.
6. Allow exact alarms + notifications when the app asks, and keep
   the phone on + online at post time.
