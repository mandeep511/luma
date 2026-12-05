# First run: welcome, photo access, the instant grid and the AI awakening

Status: design spec, 9 October 2026. Prototype: `design/explorations/first-run/index.html` (clickable end to end, light/dark, world controls for Android version, network, power, storage, SD card and motion; "Start from" jumps to returning, upgrade, reinstall, revoked and empty-phone variants). Directions board: `design/explorations/first-run/directions.html`.

Read with: `../spec.md` (§Navigation, §All, screen 18 Sources), `../architecture/ml-runtime.md` (§4.4 execution contexts, §4.5 power, §9 failures, §10 making AI feel instant, §15 D2/D4), `../architecture/telemetry.md` (T4, §1), `../design-system.md`, `notifications.md` (owner of every notification and of the `POST_NOTIFICATIONS` ask), `empty-edge-states.md` (owner of in-app empty/limited/revoked panels; this spec reuses its copy), `../research/all-timeline.md` (state table), `../research/folders-organization.md` (missing-photo diagnosis). Motion curves and springs: `motion.md` once it exists. It did not exist when this was written; this spec defines what happens and gives starting durations from `design-system.md` §5.

Design skills applied: `anthropic-skills:design-taste-frontend`, `anthropic-skills:frontend-design`, `frontend-design:frontend-design`. Three principles taken from them:
- Spend boldness in one place: the wall-to-grid hang, with everything around it quiet.
- Design every state, not just success: loading, partial, denied, blocked, offline, low storage, paused.
- No AI tells: no purple glow, no centred hero, no filler copy, and no non-composited motion.

Markers: **NEW** = component or token not in `:core:designsystem` yet. **[verify]** = platform behaviour or number to check against current docs or a device before code depends on it.

---

## 1. The idea in one paragraph

Most galleries open with a permission wall, then a spinner. Gallery opens like a gallery the evening before an opening night: an unhung wall of empty frames, the name, one line, one button. When the person says yes, their own newest photos are the first pixels Gallery ever shows. They fill the frames, then each frame glides down into its exact tile in All. No spinner, no "loading your library", no tour. The AI never interrupts that moment. Two seconds later, a small invitation rises from the Search circle, and if they accept, the circle grows a fine bronze ring that fills as Gallery understands their photos, newest first. When enough is understood to be useful, the circle breathes once and says so. When all of it is done, the ring closes and disappears. The person learns what the app can do by watching it become able to.

Five rules this design keeps:

1. **Photos before promises.** Nothing about AI is said until the person has seen their own photos in Gallery.
2. **One decision per step.** Each screen asks one question, with every answer equally honest. Faces get equal-weight buttons.
3. **Never a spinner.** Layout is known before pixels; pixels develop in place; anything slow shimmers only its own tile.
4. **The indicator lives where the payoff lives.** Progress is a ring on the Search circle, not a banner over the photos.
5. **Nothing leaves without the person knowing.** The privacy page lists everything that ever leaves, which is two things.

## 2. Flow

```
Cold start (system SplashScreen: canvas + mark slot)
  │
  ▼
Welcome ──[Show my photos]──▶ Access explainer ──[Choose access]──▶ Android permission dialog
                                   │ [Not now]                         │
                                   ▼                                   ├─ Allow all ─────────────▶ Instant first grid (§6)
                              All · "none" panel                       ├─ Select photos ─▶ picker ▶ Instant first grid, limited (§7)
                                                                       └─ Don't allow ──▶ All · denied panel ─(2nd deny)▶ blocked panel ─▶ Settings ─▶ on resume ▶ grid
Instant first grid
  └─ +2.4 s, idle ─▶ Invitation callout on AI Search ──[Set up]──▶ Sheet 1/2 "Find photos by describing them"
                                                          │            ──[Turn on]──▶ Sheet 2/2 "Group photos by face?"
                                                          │                              ──[either]──▶ grid, ring starts (§9)
                                                          └─[Not now]─▶ never re-shown; entry stays in Search coverage line
Ring: waiting ▸ downloading ▸ understanding ▸ (search ready: pulse + pill) ▸ done: ring closes and fades, "ready" pill
Returning ▸ straight to All, restored anchor. Reinstall ▸ "Welcome back" ▸ access. Upgrade ▸ nothing, Search line only.
```

Decisions per step: Welcome 0 (one action). Access explainer 1 (now or not now). Android dialog 1 (Android's). Invitation 1. Search consent 1. Faces consent 1. Total in the happy path: three yeses and one Android choice, and every one is skippable.

## 3. Tokens and components

All colour, type, spacing, shape and motion come from `design-system.md` / `tokens.css`. Proposed additions:

| Token | Value (light / dark) | Use | Status |
|---|---|---|---|
| `type.brand` | Newsreader 48/52, opsz 72, tracking −1.5%, Regular | Wordmark on Welcome | **NEW** |
| `type.brandLarge` | Newsreader 88/88, opsz 72, tracking −2% | Direction B only | **NEW** (only if B is chosen) |
| `color.tileUnexposed` | `#ECE4D7` / `#1E1B17` | Tile ground before pixels arrive, and the empty-frame mat | **NEW** |
| `color.wallMat` | `#EFE7DA` / `#1A1714` | Inner mat of an empty frame | **NEW** |
| `color.exposure` | `#FFF8EC` / `#3A3229` | Develop flash layer (fades from 55% to 0) | **NEW** |
| `elevation.frame` | light: 0 1 0 ink 4%, 0 14 28 −16 umber 30%; dark: 1dp `edgeHighlight` + 0 18 32 −18 black 80% | Empty frames on the wall | **NEW** |
| `motion.develop` | 260 ms, Standard easing | Per-tile reveal | **NEW** |
| `motion.hang` | 420 ms, (0.2, 0, 0, 1), 18 ms stagger | Frame-to-tile flight | **NEW** |
| `motion.revealStagger` | 22 ms per tile, capped at 520 ms | Grid develop order | **NEW** |

| Component | From | Notes |
|---|---|---|
| `LumaButton` primary / secondary / quiet | existing | Primary 56dp on onboarding surfaces, others 48dp |
| `LumaBottomSheet` | existing | Sheets 1/2, 2/2, status, notification pre-prompt, morning note, sources |
| `LumaListRow` + `LumaIconWell` | existing | Fact rows in the consent sheet, Sources rows |
| `LumaStatePanel` | existing | Access panels (kind Unavailable / Empty), copy from `empty-edge-states.md` |
| `LumaRootDock`, `LumaAiSearchButton` | existing | AI Search gets the progress ring (below) |
| `LumaLinearProgress` | existing | Status sheet bar and direction B line (scaleX in draw) |
| `LumaMediaTile` | existing | Adds a reveal start time read in draw (§6.4) |
| `LumaSnackbar` | existing | "Turn it on anytime from Search." and download notes |
| `LumaWelcomeWall` | **NEW** | 8 empty frames, salon hang; hosts the hang overlay |
| `LumaFrameHangOverlay` | **NEW** | One Canvas drawing the flying photos (§6.3) |
| `LumaAiRing` | **NEW** (modifier on `LumaAiSearchButton`) | `Modifier.lumaAiRing(state: () -> AiRingState)`, draw-only |
| `LumaCallout` | **NEW** | Anchored invitation with a pointer to its anchor |
| `LumaReadyPill` | **NEW** (a `LumaSnackbar` variant without Undo: title, caption, one action) | Search ready / photos ready |
| `LumaExampleQuery` | **NEW** (a `LumaLabelChip` variant: Newsreader italic 15/20 on sand 60%) | Example searches in sheet 1/2 |
| `LumaDisclosure` | **NEW** | "How it works" expander, 48dp header row in `accent` |
| `LumaPlacard` | **NEW** | End-of-selection note in limited access (§7). Two variants: `Invite` (the access card) and `Plain` |
| `LumaPermissionChoices` | **NEW** (simple two-column list) | Explains Android's options before the dialog |

## 4. Welcome

### 4.1 Splash

The system SplashScreen (API 31+) on `canvas`, with the app-icon slot: there is no icon yet, so leave the slot empty (no placeholder art in the APK). Keep it on screen only until the first frame of Welcome or All is ready (`setKeepOnScreenCondition` false as soon as the root composable has drawn). No animated splash, no branded delay. On a returning cold start the splash hands straight to All.

### 4.2 Layout (direction A, recommended; 412 × 915dp reference, gesture navigation)

```
 0 ─ status bar inset
24 ─ ┌ wall (412 × 470dp area, 8 frames, salon hang) ────────────┐
     │  ▢▢▢▢   ▢▢▢▢▢▢▢                                         │
     │  ▢▢▢▢   ▢▢▢ ▢▢▢                                         │
     │  ▢▢▢    ▢▢▢▢  ▢▢▢                                       │
     └──────────────────────────────────────────────────────────┘
     (breathing space)
     [mark slot 40×40]                      ← 16dp margin, left aligned
     Gallery                                ← type.brand
     Describe any photo to find it, on this phone.
     [ Show my photos                     ] ← 56dp, full width − 32dp
40 ─ above screen bottom (24dp nav inset + 16dp)
```

Frames (dp, relative to the wall's top-left; frame = `wallFrame` surface, r3, 7dp border, inner mat `wallMat`):

| # | x | y | w | h | Becomes tile |
|---|---|---|---|---|---|
| 1 | 16 | 24 | 150 | 196 | 1 |
| 2 | 182 | 0 | 214 | 144 | 2 |
| 3 | 182 | 160 | 100 | 100 | 3 |
| 4 | 298 | 160 | 98 | 132 | 4 |
| 5 | 16 | 236 | 112 | 84 | 5 |
| 6 | 144 | 276 | 138 | 176 | 6 |
| 7 | 298 | 308 | 98 | 98 | 7 |
| 8 | 16 | 336 | 112 | 116 | 8 |

The frames sit on a 16dp gutter rhythm. Frame order is the reading order of the first eight tiles, so every frame lands roughly below where it hangs. Other sizes: scale the whole wall uniformly to fit `min(width − 0, availableHeight)` where `availableHeight = height − insets − panel − 24dp`. Below 50% scale, hide the wall and keep the panel (small phones, font scale ≥ 1.5, landscape). Foldables and tablets (`adaptive-layouts.md`): wall left and panel right in a 3:2 split, panel bottom-aligned.

Dark theme: each frame gets a faint warm picture-light pool above it (radial `accent` at 13%, 60dp tall, decorative). Light theme: one diagonal light sweep crosses the wall once at launch (opacity and translateX only, 2.6 s), then stays still.

### 4.3 Copy

| Element | Text |
|---|---|
| Wordmark | Gallery |
| Line (≤ 1 line at 1.0 font scale) | Describe any photo to find it, on this phone. |
| Primary | Show my photos |

TalkBack: "Gallery, heading" → line → "Show my photos, button". The wall and mark slot are decorative (skipped).

## 5. Photo access

### 5.1 Access explainer (same screen; the panel changes, the wall compacts)

On "Show my photos" the wall compacts (translateY −28dp, scale 0.78, 420 ms) and the panel crossfades to:

| Element | Text |
|---|---|
| Headline (26/32 serif) | Bring your photos in |
| Body | Gallery shows the photos and videos already on your phone and SD card. Nothing is copied or uploaded. |
| Choices (Android 14+) | **Allow all**: Everything appears, and new photos join as you take them. / **Select photos**: Only the ones you pick. Add more anytime. / **Don't allow**: Look around first and decide later. |
| Choices (Android 13 and earlier) | **Allow**: Everything appears, and new photos join as you take them. / **Don't allow**: Look around first and decide later. |
| Quiet action | Not now |
| Primary | Choose access |
| Caption | Android asks next. You can change this anytime. **What Gallery can see** (link to Privacy, §11) |

`LumaPermissionChoices`: label column 136dp, gap 12dp, rows 12dp vertical padding, `divider` hairlines; at font scale ≥ 1.3 or width < 360dp the label stacks above its description. No option is marked "recommended"; the descriptions carry the trade-off.

### 5.2 Permissions requested

| Android | Request | Notes |
|---|---|---|
| 14+ (API 34+) | `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`, `READ_MEDIA_VISUAL_USER_SELECTED` in one request | The system shows Select photos and videos / Allow all / Don't allow. A partial grant returns only `…USER_SELECTED` |
| 13 (API 33) | `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO` | All or nothing |
| 12 and earlier | `READ_EXTERNAL_STORAGE` | All or nothing |
| All | `ACCESS_MEDIA_LOCATION` in the same request | Needed for un-redacted EXIF GPS (place names in date headers). It has no separate dialog on most builds **[verify]**; if denied, places are simply absent, never guessed |

Never request `MANAGE_EXTERNAL_STORAGE`. Never request notifications here (`notifications.md` §2: never at first launch).

Denial bookkeeping: count denials per install. Treat a denial as permanent ("don't ask again") when the request returns denied and `shouldShowRequestPermissionRationale` is false after at least one prior denial (Android 11+ auto-blocks after the second denial **[verify]**). Re-read the grant in `onResume` every time: it can change in Settings, or from the system's limited-access re-prompt.

### 5.3 What each answer leads to

| Answer | Result |
|---|---|
| Allow all | §6 instant first grid |
| Select photos and videos | System picker → §6 with only the chosen items → §7 limited state |
| Don't allow (first time) | All with the **denied** panel |
| Don't allow (second time, blocked) | All with the **blocked** panel → Settings |
| Not now (ours) | All with the **none** panel. The dock works; Folders and Explore show their own access panels |

### 5.4 Access panels on All

Layout (`LumaStatePanel`, `LowerStart`): starts 136dp from the top (below the root header), 16dp margins. Empty-frame plate (168 × 128 and 96 × 128dp frames, 16dp gap, 24dp above and 36dp below), headline 26/32 serif, body 14/20 max 340dp, primary 56dp. Header subtitle is blank. The dock stays.

| Panel | Headline | Body | Action | Owner of copy |
|---|---|---|---|---|
| none | Your photos will appear here | Gallery needs your OK to see the photos on this phone. Nothing is copied or uploaded. | Choose access | this spec |
| denied | Gallery can't see your photos yet | They're safe on your phone. Allow access and they'll appear here straight away. | Choose access | this spec |
| blocked | Gallery can't see your photos yet | Android won't ask again, so this takes a moment in Settings: 1. Open Settings 2. Permissions › Photos and videos 3. Choose Allow all | Open Settings (`ACTION_APPLICATION_DETAILS_SETTINGS`) | this spec |
| revoked | Gallery can't see your photos right now | Photo access was turned off in Android settings. Nothing was deleted. Your collections, edits and people come back with access. | Turn on photo access | `empty-edge-states.md` `access_revoked` |
| partial, 0 chosen | No photos shared with Gallery yet | Gallery sees only the photos you pick. Pick some now, or allow access to all photos. | Pick photos | `empty-edge-states.md` `access_limited_none` |
| granted, 0 items | The first photo goes here | Photos you take or save on this phone appear here by themselves. Photos on an SD card or in another app's folder can be added too. | Open camera / Add a folder | `empty-edge-states.md` `library_empty` |

When access arrives while a panel shows (back from Settings, or the dialog), the panel fades out (120 ms) and the grid develops in reading order (§6.2), with no screen change. Revoked: cached thumbnails are not drawn (privacy follows the grant).

### 5.5 SD cards and other sources

- SD cards and USB drives that MediaStore indexes are included automatically; nothing to ask. When more than one volume contributes, the All subtitle names them: "8,240 photos · phone and SD card" ("phone and SD card" is a link to the Sources sheet). With one volume: "8,240 photos".
- Sources sheet (tap the subtitle link, or View options › Sources): Phone (count), SD card (count, "included automatically"), USB drive (when attached), **Add a folder**: "For folders Android keeps out of galleries, or a USB drive" (SAF `ACTION_OPEN_DOCUMENT_TREE`, persisted grant). Footer: "Removing an SD card never removes its photos from Gallery's memory. They come back when it does."
- First run never asks about extra folders. The full Sources screen is mock 18.
- SD card removed during the first sync: items already seen keep their identity and show the `SourceUnavailable` tile treatment from `empty-edge-states.md`. Nothing is tombstoned.

## 6. The instant first grid

### 6.1 What the person sees (direction A)

| t (from dialog dismiss) | What happens |
|---|---|
| 0 ms | The dialog closes. Under it, All is already laid out: header, first date headers, tile grid in `tileUnexposed`. The wall is still on top |
| 0–320 ms | The eight frames fill with the eight newest photos: each photo develops in its mat (opacity 0→1 over 260 ms, with the exposure layer fading 55%→0), staggered 40 ms |
| 560 ms | The hang. Each frame's photo flies to its tile (420 ms, emphasized decelerate, 18 ms stagger), changing from the frame's crop to the square tile's crop with no distortion. The wall fades out (240 ms). Every other visible tile develops in reading order (22 ms stagger, starting at +160 ms, capped at 520 ms) |
| 860 ms | The dock rises 12dp into place (240 ms) |
| ~1.1 s | Choreography complete. The ninth tile onward have been touchable since 0 ms |
| +2.4 s idle | Invitation callout (§8.1) |

Any touch at any moment completes everything to the final state in the next frame. The grid underneath was always real.

Directions B and C: the wall doesn't exist, so the grid develops in a diagonal sweep (B, delay ∝ 0.9x + 0.6y, capped at 640 ms) or in reading order in place (C). Reduced motion (all directions): the welcome fades out in 120 ms and all visible tiles fade in together over 120 ms; no hang, no stagger.

### 6.2 What must be true underneath (engineering contract)

Targets for the Pixel 9 benchmark build **[verify on device]**:

1. **Query on the result callback.** In `onRequestPermissionsResult` (or the ActivityResult callback), start the first-page MediaStore query on an IO dispatcher: `_ID, DATE_TAKEN, DATE_ADDED, DATE_MODIFIED, MEDIA_TYPE, DURATION, WIDTH, HEIGHT, ORIENTATION, BUCKET_ID, VOLUME_NAME`, sorted by `DATE_TAKEN DESC, DATE_ADDED DESC, _ID DESC`, `LIMIT 60` (`QUERY_ARG_LIMIT`). Target ≤ 50 ms. Count query in parallel.
2. **Layout before pixels.** Tiles are uniform squares, so the grid's geometry needs only the first page's dates. Draw the first frame of All (header, date headers, unexposed tiles) as soon as the first page arrives. Target: first All frame ≤ 100 ms after dismiss.
3. **Thumbnails for the viewport only.** `ContentResolver.loadThumbnail(uri, Size(cellPx, cellPx), cancellationSignal)` for the ~18–24 visible tiles plus one row, on the bounded thumbnail pool, into the memory LRU. No full decodes. Target: viewport complete p95 ≤ 400 ms (inside spec's cold useful viewport p95 < 1 s).
4. **Reveal in reading order, not arrival order.** A tile may develop only when its predecessor has started, or after waiting 120 ms for it. This prevents a scattered popcorn reveal.
5. **The hang is opportunistic.** Start it when the first eight thumbnails are ready, or at 300 ms, whichever comes first. If they aren't ready at 300 ms, skip the hang: fade the wall and develop normally. Speed is never traded for theatre.
6. **No spinner, ever.** A tile still empty at 600 ms (slow SD card, cloud provider) shows the shared shimmer (`LumaShimmerClock`) on that tile only.
7. **The catalogue catches up behind.** Full MediaStore sync into Room starts at background priority after the viewport completes. The grid pages straight from MediaStore until Room has caught up, then swaps to Room keyed by media ID, so the swap is invisible. The date rail appears once dates for the whole library are known (seconds); until then, normal fling works.
8. **Nothing AI runs.** No model loads, no hashing, no inference until consent (§8). Telemetry records only the timings in §13.

### 6.3 The hang in Compose

- `LumaFrameHangOverlay` is one full-screen `Canvas` above the grid. It receives eight `(fromRect, toRect, imageBitmap)` triples once. `fromRect` comes from the wall's frame geometry (known constants × wall scale). `toRect` is computed arithmetically from grid geometry (margin, gutter, column width, header heights), not from per-tile `onGloballyPositioned`.
- A single `Animatable<Float>` per flight (or one master clock with stagger offsets) is read **only inside the draw lambda**. Draw: `clipRect(lerp(from, to, t))`, then the bitmap scaled uniformly with center-crop to cover the current clip. This is the CSS prototype's "transform the container, counter-scale the image" done in draw. There is no layout animation and no recomposition per frame.
- The eight target tiles are drawn with alpha 0 (a `ghost` flag read in the tile's draw node) until their flight lands, then flip to 1 on the same frame the overlay stops drawing them.
- One light haptic tick (`SEGMENT_FREQUENT_TICK`, API 34; `CLOCK_TICK` below) when the last frame lands. Nothing else in first run vibrates.

### 6.4 Develop in Compose

`LumaMediaTile`'s draw node gets a `revealStartNanos: Long` (0 = drawn normally). In draw: `a = clamp((frameTime − revealStart) / 260 ms)`, image alpha `easeStandard(min(1, a / 0.6))`, exposure overlay `drawRect(exposure, alpha = 0.55 × (1 − easeStandard(a)))`. The frame clock invalidates only the tiles that are still revealing (each tile asks for the next frame while a < 1). No recomposition, no relayout. On lazy-item reuse the value resets to 0, which snaps.

## 7. Limited access (Android 14+ "Select photos")

The limited state must never look like missing photos. It says plainly that this is a selection, and offers a calm path to more.

- **Subtitle** (replaces the count): "{n} photos you chose · **Show more**". Use "items" when the selection includes videos and photos and "videos" when only videos were picked (rule from `empty-edge-states.md`). "Show more" re-requests the permission, which on Android 14 shows the system's limited-access dialog (Select more photos and videos / Allow all / Keep current selection **[verify wording]**).
- **Grid**: only the chosen items, in normal date sections. No ghost tiles and no blank gaps, because Gallery can't know what it can't see.
- **End-of-selection note** (`LumaPlacard`, NEW), after the last tile, always one of two variants:
  - Geometry (both): 28dp top margin, 16dp side margin, hairline `divider` on top, a 4dp `selectionStroke` bar on the start edge that stretches to the content height, 14dp gap, 16dp top padding, 24dp bottom margin. No surface, no elevation, no photo ghosts (Plate/Ink voice, `empty-edge-states.md` §1: Gallery must not imply photos it cannot see).
  - **`Invite` (the access card)**, shown while the card is eligible (below):
    - Title (`title` 18/24 Newsreader, balanced wrapping): **That's the whole guest list**
    - Body (`body` 14/20, `contentSecondary`): Gallery can see the {n} photos you invited. Allow all photos and the rest can join too.
    - Caption (`caption` 12/16, `contentSecondary`): Fine either way. The rest stay untouched on your phone.
    - Actions, 14dp below the caption, start-aligned, 8dp gap: **Allow all photos** (primary sand `LumaButton`, 48dp) and **Not now** (`LumaTextButton`, quiet, 48dp). One primary only; the subtitle's "Show more" is the quiet path to the picker.
  - **`Plain`**, shown otherwise: title **That's everything you've shared**; body Gallery can see the {n} photos you picked. The rest are still on your phone, untouched.; caption New photos you take won't appear here until you add them.; one secondary action **Show more photos** (outline `LumaButton`).
  - Units: "photos" by default, "items" when the selection mixes photos and videos, "videos" when only videos were picked; "the 1 photo you invited" for one.
- **Action behaviour.** *Allow all photos* re-requests the media permission. On Android 14+ the system shows its limited-access dialog (Select more photos and videos / Allow all / Keep current selection **[verify wording]**). Allow all: the card leaves and the rest of the library fills in place under the §6 develop rule, with the subtitle moving to the full count. Keep current selection: counts as a dismissal. If the request returns without showing a dialog (the system suppresses repeats **[verify]**), the same tap opens Android's app settings on Permissions › Photos and videos, with the three-step help of the blocked state (§5, "Choose Allow all"). *Not now* swaps the card for the `Plain` variant in place (180ms cross-fade, no travel; it is at the end of the grid, so nothing above moves).
- **Dismissal and reappearance.** The card is gentle by construction: it exists only at the end of the selection, so it appears only when the person has scrolled there. No timer, no notification, no banner, no top-of-screen chrome.
  - Persisted in preferences: `dismissedAtEpochDay` and `dismissCount` (0 to 3). Neither carries an identifier.
  - After *Not now* (or *Keep current selection*) the card does not return for **30 days**. After 30 days it returns once, again only at the end of the grid. Its lifetime limit is **3 dismissals**; after the third, the `Plain` placard stays for good, and Settings › Sources › Photo access always offers *Allow all photos*.
  - Never shown: while the grid shows `first_sync` or the placeholder, with 0 items chosen (the `access_limited_none` panel owns that), on Android 13 and earlier (no limited state), while a higher-precedence state shows (`empty-edge-states.md` §6), or after the person has granted all photos. Changing the selection through the picker does not reset the counter.
- **Copy options** (title / line; all keep the caption above; sentence case, no exclamation marks, no emoji):

  | # | Title | Line | Verdict |
  |---|---|---|---|
  | 1 | **That's the whole guest list** | Gallery can see the 48 photos you invited. Allow all photos and the rest can join too. | **Chosen** |
  | 2 | Your other photos are waiting outside | Politely, we hope. Allow all photos and Gallery will let them in. | Runner-up |
  | 3 | Gallery is peeking through a keyhole | It can see 48 photos. Allow all for the full view, or carry on choosing. | Runner-up |
  | 4 | Roll call: 48 present | The rest of your photos haven't been asked in yet. Allow all photos to take attendance. | Runner-up |
  | 5 | Only 48? You've surely taken more | Allow all photos and Gallery can meet the rest. | Rejected: teases the person about their own library |
  | 6 | Shall we open the whole album? | Gallery sees 48 photos now. Allow all photos and it can show the rest too. | Rejected: correct but forgettable |
  | 7 | A small favour, whenever you like | Allow all photos and Gallery can find the rest. | Rejected: asks without a reason or a smile |
  | 8 | Plot twist: there's more | Allow all photos and Gallery can find the other ones too. | Rejected: jokey without saying what Gallery can see |

  **Why #1.** It extends the placard's own idea (a selection) into one image, "invited", so the person is the host and not a defaulter. It states the true cause (Gallery sees only what you invited) without implying photos are missing. "Can join too" is an offer, and the caption's "Fine either way" removes any pressure. It uses plain words, one smile and no exclamation mark, so it still reads well on the third viewing. The alternates stay here for a future copy test.
- **Dark mode.** Tokens only: title and primary label in `content`, body and caption in `contentSecondary` (5.52:1 dark, 4.64:1 light), primary fill `sand` (dark variant) with its on-sand text, bar `selectionStroke`, hairline `divider`. No shadow, no tint, nothing hard-coded, so the card needs no dark-specific asset.
- **Font scale 1.3 to 2.0.** The title wraps to as many lines as it needs (balanced); the bar grows with the content; at 1.5x and above the two actions stack in one start-aligned column with a 4dp gap (each 48dp tall, the primary at the full text-column width at 2.0x). At 2.0x on a 412dp phone the card is about 300dp tall and fits above the dock on one screen.
- **TalkBack.** The card is a container read in order after the last photo: title (heading) "That's the whole guest list", the body, the caption, then "Allow all photos, button, opens Android's photo access choices", then "Not now, button, hides this note for 30 days". The `Plain` variant reads title, body, caption, "Show more photos, button". No live region and no announcement on appearance. Targets are 48dp. Reduced motion: the swap is a 120ms fade.
- **Telemetry** (enums and numbers only; also in §17): `permission.card_shown` (once per eligible appearance, by `dismiss_count`), `permission.card_action` (`allow_all` or `not_now`, by `dismiss_count`), `permission.card_outcome` (`full`, `partial`, `keep`, `settings`, `no_dialog`). The generic `ui.state_shown[access_limited × all]` fires as for any state (`empty-edge-states.md` §5).
- **Coordination.** `empty-edge-states.md` `access_limited` specifies the same treatment: the subtitle plus this end-of-selection card, with no status line above the grid. Both prototypes build the two variants once and toggle `hidden`: `design/explorations/first-run` (control "Photo access card") and `design/explorations/states` (`access_limited`).
- Understanding works on the chosen photos only. Search's ready threshold (§9.3) uses the chosen count. Folders shows only folders that contain chosen items, with the same subtitle wording.
- When the selection changes (re-prompt or Settings), tiles appear or disappear in place, without a screen change. Removed items fade out over 120 ms. The anchor is kept using the media-ID-plus-offset rule from the spec.

## 8. AI awakening: consent

### 8.1 The invitation

`LumaCallout` (NEW), anchored to the AI Search circle: 300dp wide, right margin 16dp, bottom edge 24dp above the dock top (104dp from the screen bottom at the reference size), r16, `surfaceOverlay`, `chromeEdge`, warm shadow, a 12dp rotated-square pointer centred on the circle.

- Text (body 14/20, `content`): Gallery can understand what's in your photos, so you can find any of them by describing it. It all happens on this phone.
- Actions (quiet text buttons, 48dp): Not now · **Set up** (`accent`).
- **When:** once per install, 2.4 s after the first grid's viewport completes, and only if no touch has happened in the last 1.2 s, no scroll is in progress, no sheet is open and at least one photo is visible. If the person is busy, wait for the next 1.2 s idle window, up to 60 s. After that, don't show it this session.
- **Not now:** a snackbar: "Turn it on anytime from Search." The callout never returns. The entry point lives in Search's coverage line: "Dates, places and file names work now. **Turn on describe to find**".
- **Ignored** (the person navigates away): treated as Not now, without the snackbar.
- TalkBack: announced as a dialog once ("Gallery can understand…"), focus moves to it, Back dismisses it as Not now.

### 8.2 Sheet 1 of 2: search

`LumaBottomSheet`, padding 8/16/40, handle 32 × 4dp.

| Element | Text |
|---|---|
| Count (caption) | 1 of 2 |
| Headline | Find photos by describing them |
| Body | Gallery looks at each photo once and remembers what's in it, so a few words find it later. |
| Examples (`LumaExampleQuery`) | mum's birthday cake · receipt from the dentist · red bicycle |
| Fact 1 (download) | **One download, 388 MB**: Over Wi-Fi, in the background |
| Fact 2 (power) | **The first pass waits for a charger**: After that, new photos are added above 50% battery. Pauses when your phone is warm or saving battery |
| Fact 3 (privacy) | **Your photos stay on this phone**: What leaves this phone (link → §11) |
| Disclosure | How it works |
| …inside | Newest photos first, so recent ones are searchable soonest. Dates, places and file names work straight away. |
| | When you leave Gallery it keeps going quietly while charging. Nothing pops up; to watch progress from the notification shade, use Finish now. |
| | Slider: After the first pass, keep going on battery above **50%** (20–90%, step 5) |
| | Once done, it takes about 3 MB of space for every 10,000 photos. |
| Primary | Turn on |
| Quiet | Not now |

The 50% always shows the current threshold (ml-runtime §4.4, D2). 388 MB is the publisher's figure for `embeddinggemma-2-text-vision-440m-litert-lm` (spec §Model choices). Show the real pack size from the manifest at runtime. "About 3 MB per 10,000" is D4 arithmetic (288 B/item).

Variants (only the affected rows change):

| Condition | Fact 1 | Actions |
|---|---|---|
| On mobile data | **One download, 388 MB**: Waits for Wi-Fi, unless you choose mobile data | Turn on (waits for Wi-Fi) / Turn on and use mobile data / Not now |
| Offline | **One download, 388 MB**: Starts when you're back online | Turn on / Not now |
| Low storage (free < pack + 32 MB margin) | **Needs 420 MB free** (error tone): 260 MB free now. Browsing works as usual. | Free up space (`ACTION_MANAGE_STORAGE`) / Turn on when there's room / Not now |
| Metered Wi-Fi or roaming | treated as mobile data | same as mobile data |

### 8.3 Sheet 2 of 2: faces (explicit consent)

| Element | Text |
|---|---|
| Count | 2 of 2 |
| Headline | Group photos by face? |
| Body | Gallery can notice the same face across photos, so you can find the people you love. Face groups are made and kept on this phone. Names are only the ones you type, and you can delete face data anytime. |
| Fact | **About 40 MB more**: Downloads with the search pack |
| Actions (equal weight, side by side) | Don't use faces · Turn on face groups |
| Caption | Wardrobe asks on its own, the first time you open it. |

Both buttons are `LumaButton` secondary, 56dp, equal width, with no default focus, no colour bias and no pre-selection. This is the dark-pattern guard for biometric-like data. At font scale ≥ 1.3 they stack, "Don't use faces" first. The 40 MB is an estimate for a face detector plus identity model (spec §Model choices: YuNet/SFace class) **[verify]**. Faces off means no face detection crops are kept, and People isn't offered in Explore until turned on (Settings › People).

After either answer the sheet closes and the ring starts (§9). Snackbar, chosen by condition: "Downloading now. Keep browsing; nothing waits for it." / "The download starts on Wi-Fi. Browse as usual." / "The download starts when you're back online. Browse as usual." / "The download starts when there's room for it."

## 9. AI awakening: the progressive reveal (direction A, recommended)

### 9.1 The ring

`Modifier.aiSearchRing(state: () -> AiRingState, onSearch)` on the Search target. **26 November 2026 dock refinement:** the horizontal target sits after an inset divider inside the shared 60dp capsule; the rail keeps a standalone circle. The ring uses its measured target bounds, a 2dp stroke and round caps, starting at 12 o'clock and running clockwise. Its radius reserves clearance for the 1.07 readiness breath so it stays inside the shell. Progress remains draw-only.

| State | Track | Arc | Glyph |
|---|---|---|---|
| Off (no consent) | none | none | search glyph |
| Waiting (Wi-Fi / online / space) | dashed 2/4dp `outline` | none | search glyph |
| Downloading | `divider` | `outline`, fraction = MB / pack MB | search glyph |
| Understanding | `divider` | `accent`, fraction = understood / accessible | search glyph; sparkle turns `accent` once search is ready |
| Paused (user, thermal, saver) | `divider` | `accent` at 45% | same |
| Done | `divider` | full `accent` for 1.4 s, then track and arc fade out over 600 ms | sparkle stays `accent` |
| Upgrade re-index | none (search fully works) | none | normal |

Content description: "Search. Understanding · 31%" / "Search. Waiting for Wi-Fi" / "Search". Announced on focus only, never as a live region.

### 9.2 Order of work

Newest first (ml-runtime §10.6 viewport-first applies: if the person scrolls into an unindexed region and settles, those photos jump the queue). Exact metadata search (dates, places, folders, file names) works from the first second, and OCR results join as the text pass covers photos.

### 9.3 Search becomes ready

`readyAt = total < 500 ? total : min(2,000, ceil(0.25 × total))` accessible photos understood.

When it's crossed, once:

- The circle breathes (scale 1 → 1.07 → 1, 700 ms) and its sparkle turns `accent`.
- `LumaReadyPill` above the dock (16dp margins, bottom 104dp): **Search is ready for your newest 2,000 photos**, caption "Still learning the rest. Try "beach at sunset".", action **Try it** (opens Search with the field focused). Auto-dismisses after 6 s (scaled by the accessibility timeout). If the person isn't on All, it's held and shown on the next visit to All.
- No haptic, no sound, no notification.

### 9.4 What Search shows while it learns

Coverage line, 56dp minimum, below the field; tapping it opens the status sheet (§9.6):

| State | Text (numbers in their own fixed-width slots, tabular figures) |
|---|---|
| Off | Dates, places and file names work now. **Turn on describe to find** |
| Waiting, Wi-Fi | The 388 MB download starts on Wi-Fi. Dates, places and file names work now. |
| Waiting, offline | The 388 MB download starts when you're back online. |
| Waiting, space | The download needs 420 MB free. There's 260 MB free now. |
| Downloading | Downloading the search pack: **212** of 388 MB. Dates, places and file names work now. |
| Understanding | **2,140** of **8,240** photos searchable. Still learning, newest first. |
| Paused | {reason} **4,200** of **8,240** photos are searchable. Reasons: Paused by you. / Paused to keep your phone cool. / Paused while battery saver is on. / Waiting for the charger (first pass). / Waiting for 50% battery (after it). |
| Done | All **8,240** photos searchable. |
| Upgrade | Improving search with the new model: **31,200** of **52,000**. Search works fully meanwhile. |
| No access | Search needs photo access first. |

Below it, three groups appear as they become true:

- **Try**: Today · Goa · Videos · Screenshots (metadata, always available).
- **People**, when faces are on and at least 3 groups of 5+ photos exist: up to 5 covers (64dp rounded squares, 16dp radius), labelled "Add name". The fifth reads "+{n}" when there are more.
- **Gallery can find**: a chip for each standing query (ml-runtime §10.4) whose materialized result list reaches 12 confident matches. Chips are appended once, in the order they qualify, with their count (rounded to tens above 100). Starter set: Beaches, Food, Documents, Evenings in, City at night, Mountains, Forests, Sunsets, Portraits, plus Receipts, Pets and Screenshots when present. This is where the person watches the app learn their life: the chips arrive one by one, and every one is a working search.
- Before any chip qualifies: "Things Gallery can find will appear here as it learns."

### 9.5 Done

- The ring closes, holds 1.4 s, fades (§9.1).
- Pill: **Your photos are ready to search**, caption "All 8,240 understood, including 14 people. Name them whenever you like." (without faces: "All 8,240 understood."), action **Search**, 5 s.
- If the work finished while Gallery was closed (typically overnight on the charger), the next open of All shows the **morning note** sheet once instead (from direction C): count "This morning", headline "Gallery learned your 8,240 photos", body "It worked overnight while your phone charged. Here's some of what you can find now.", the found chips, "It also noticed 14 people. Give them names whenever you like." (faces on), actions **Start searching** / Later.

### 9.6 Status sheet, background work and notifications

Status sheet (`LumaBottomSheet`), opened from the coverage line or direction B's line:

- Headline: Photo understanding
- Sentence (changes only with the state): Newest photos first. Search already covers what is done. / Downloading the search pack. Dates, places and file names work now. / {pause reason} / Every photo is understood.
- Progress: "**4,200** of **8,240** photos" (or "**212** of **388** MB") over a `LumaLinearProgress`
- Slider: After the first pass, keep going on battery above **50%**
- **Finish now** (primary): only while understanding is incomplete. Enabled only while charging; otherwise disabled with the caption "Finish now works while charging. Plug in to use it." When enabled, the caption reads "Shows progress in your notifications, with Pause. Runs only while charging."
- Pause / Resume (secondary) · Download now on mobile data (quiet, only when waiting for Wi-Fi) · What stays on this phone (quiet)

Background behaviour, following `notifications.md` §5.1 and ml-runtime §4.4:

- By default, after consent, the download and understanding run as ordinary background work: WorkManager with `requiresCharging` for the first full index; once it has completed, top-ups also run with `batteryNotLow` plus the user threshold (default 50%), unmetered network for the download, and pauses on battery saver or thermal ≥ moderate. **No notification is posted on this path.**
- **Finish now** starts the `mediaProcessing` foreground service (API 35; charging only; 6 h per 24 h) with the `understanding` channel notification exactly as `notifications.md` §5.1 specifies (title "Understanding your photos", text "4,200 of 8,240. Runs only while charging.", actions Pause / Also on battery).
- The first time Finish now is tapped on Android 13+ without `POST_NOTIFICATIONS`, show the pre-prompt from `notifications.md` §2 ("Show progress while you're away?" / Not now / Continue) and then the system dialog. If the person declines, Finish now still runs. First run never asks for notifications at launch.
- Background indexing posts no notification; only Finish now (or an equivalent explicit long run) does. This matches ml-runtime §4.4 and §15 D2 and `notifications.md` §5.1. During the first full index Finish now runs only while charging; afterwards it may also run above the battery threshold.

### 9.7 Directions B and C (not recommended)

- **B, status line:** a caption and 2dp hairline under the All header: "Understanding · 31%" → "Search is ready · understanding · 74%" → "Your photos are ready to search", then it collapses after 2.4 s. Tap opens the status sheet. Clear, but it is AI chrome on the photo surface, which the spec keeps free ("No AI feed competes with the photos").
- **C, morning note:** nothing visible except Search's coverage line until done; then the morning note (§9.5). Calm, but silent through the whole first session.

## 10. Copy that recurs

| Moment | Text |
|---|---|
| Snackbar after Not now (invitation or sheet 1) | Turn it on anytime from Search. |
| Ready pill | Search is ready for your newest {readyAt} photos / Still learning the rest. Try "beach at sunset". / Try it |
| Done pill | Your photos are ready to search / All {n} understood, including {p} people. Name them whenever you like. / Search |
| Finish now toast | Gallery will keep going while you're away, while charging. |
| Sources footer | Removing an SD card never removes its photos from Gallery's memory. They come back when it does. |

Numbers use the device locale's grouping (8,240 / 8.240 / 8 240). Plurals go through `pluralStringResource` ("1 photo you chose").

## 11. Privacy promise

Reached from the access caption ("What Gallery can see"), sheet 1's fact 3, the status sheet, and Settings › Privacy. A full screen with a task app bar (back).

**What stays, and what leaves**
*Gallery is built to work without the internet. Here is everything, in plain words.*

**Stays on this phone**
- **Your photos and videos**: Gallery reads them where they already are. It never copies them to a server.
- **What Gallery learns**: Descriptions for search, text it reads in photos, and face groups if you turn them on. Delete any of it in Settings, anytime.
- **Your searches and names**: Names exist only because you typed them.
- **Speed and battery stats**: Gallery keeps numbers like "how fast the grid opened" so it can stay fast. They hold no photos, names or places, and they're never sent anywhere.

**Leaves this phone**
- **Downloading the learning packs**: Gallery fetches its models from a download server, like any app update. That server sees your phone's internet address. It learns nothing about your photos.
- **Only if you ask, later**: Some extras, like making a picture of an outfit, can use an online service. Before anything goes, Gallery shows exactly which pictures will be sent and asks every time.

**Never**
- **No account, no ads, no tracking**: There's nothing to sign in to and nobody to sell to.

Truth checks: telemetry is local-first, and its optional OTLP exporter is off unless a developer configures an endpoint (telemetry.md §9). If that ever ships enabled by default, this page must change. Remote generation is governed by `generation-providers.md` (per-request disclosure).

## 12. Returning user, upgrade, reinstall

| Variant | Behaviour |
|---|---|
| Returning, cold start | System splash → All, restored to the media-ID anchor. No onboarding, no prompts. The ring reflects current understanding. A "ready" or "done" moment that happened while away is delivered once (§9.5). Re-check the grant in `onResume` |
| Returning, access reduced (full → selected) | Limited state (§7), no announcement beyond the subtitle; the access card appears only when the person scrolls to the end |
| Returning, access revoked | Revoked panel (§5.4). Understanding pauses; vectors are kept but hidden (ml-runtime §9) |
| Returning after Not now | Nothing is asked again automatically. Entry points: Search coverage line, Settings › Photo understanding |
| Update | No what's-new screen and no badge. A model upgrade builds a shadow index (ml-runtime §3.4); only Search's coverage line mentions it ("Improving search with the new model…"); no ring. A new feature that needs consent asks in context when first opened. Notes live in Settings › About › What's new |
| Reinstall, settings restored (Auto Backup restored preferences; runtime permissions and `noBackupFilesDir` are not restored) | Welcome screen with the panel: headline "Welcome back", body "Your settings came back with this phone's backup: face groups on, new photos added above 50% battery. Gallery will learn your photos again, on this phone.", actions Start fresh (quiet) / Show my photos (primary) → access step. After the grant, understanding resumes under the restored consents, on the restored network rule (Wi-Fi by default), with no sheets. Start fresh clears consents and returns to the normal first run. Names and collections come back only from a Gallery metadata file (folders research P1), offered in Settings › Backup, not here |

## 13. States and errors (first-run scope)

| Situation | Behaviour |
|---|---|
| Offline during consent | Accept consent; ring dashed; coverage line "starts when you're back online"; WorkManager network constraint resumes automatically |
| Mobile data only | Waits for unmetered network unless the person chose mobile data (sheet 1 variant or status sheet) |
| Download interrupted | HTTP range resume; up to 3 retries with backoff; then coverage line and status sheet: "Download paused. **Retry**" |
| Download corrupt (SHA mismatch) | Delete and re-download once silently; then "The download didn't check out. **Try again**." |
| Low storage before download | Sheet 1 low-storage variant; ring dashed; rechecked on resume and on `ACTION_DEVICE_STORAGE_OK` |
| Storage fills during understanding | Stop writes, keep what's committed (ml-runtime §9); Paused with "Paused: phone storage is full. **Manage storage**" |
| Battery saver, off-charger during the first full index, battery below the threshold afterwards, thermal | Paused with its reason; resumes on its own; no notification on the default path |
| 4 GB device | Same flow. Single-heavy-model mode (ml-runtime §9). Search's ready threshold is unchanged |
| Tiny library (< 500) | Ready only at 100%; ready and done collapse into one pill ("Your photos are ready to search") |
| Huge library (100k+) | Ready at 2,000 newest; ring fraction is of accessible photos; coverage numbers keep fixed slots for 6–7 digits |
| Process death during the hang | Next start goes straight to All (no replay) |
| Process death mid-download or mid-index | Resumes from the ledger (ml-runtime §1.6); the ring continues from its last fraction |
| Permission changed while app is in the background | Re-read in `onResume`; limited/revoked/full applied in place |
| Only videos picked | "{n} videos you chose"; the placard says "videos" |
| User picks 0 in the system picker | Partial-zero panel (§5.4) |
| Android 13 and 12 | No limited state; two-row choices list; system dialog differs (§5.2) |
| Work profile / second user | Each profile runs its own first run; nothing crosses profiles |
| Picker reopened from Settings, or the limited re-prompt keeps the current selection | No change, no message |

## 14. Accessibility

- **TalkBack order.** Welcome: wordmark (heading) → line → Show my photos. Access: headline (heading) → body → choices (list, n items) → Not now → Choose access → caption → link. Panels: headline → body → steps → action. Sheets: count → headline (heading, initial focus) → body → examples → facts → disclosure → actions. Callout: focus moves in when shown, Back = Not now.
- **Announcements.** On grant: "Showing 8,240 photos" (polite, once). Ready: the pill is a polite live region announced once. The ring and coverage numbers are never live regions; the coverage line announces at most once every 10 s while focused (matches `empty-edge-states.md`).
- **Targets.** All actions ≥ 48dp. Primary onboarding buttons are 56dp. Links in captions get 48dp touch height through padding.
- **Font scale 1.3–2.0.** Panel copy wins over the wall: the wall scales down to fit, and hides below 50%. Choices stack. Faces buttons stack. The callout grows in height, up to 60% of the screen, then scrolls. Pills wrap to two lines. The dock follows its own font-scale rule (design-system §6.9).
- **Contrast.** All text pairs come from `ContrastTest`. The exposure layer and picture lights are decorative. The ring isn't the only progress signal (the coverage line and status sheet say the numbers).
- **Reduced motion** (system "Remove animations" or the app setting). No light sweep, no hang, no frame stagger, no wall compaction travel (crossfade instead), no pulse, no chip rise. Tiles fade in together (120 ms). The ring updates without fades. Direct input is never slowed.
- **Keyboard, switch access, stylus.** Every step is reachable and operable. The permission dialog is the system's.
- **RTL.** The wall mirrors (frames flip on x; the hang still maps frame i → tile i in reading order). The placard bar moves to the start edge.

## 15. Motion summary (what; `motion.md` owns how)

| Moment | Property | Duration / easing (starting values) |
|---|---|---|
| Frames hang in on launch | opacity, translateY 8 → 0 | 520 ms, decelerate, 45 ms stagger |
| Light sweep (light theme) | opacity, translateX | 2.6 s once |
| Welcome → access | panel crossfade + 12dp rise; wall translateY/scale | 200/240 ms; 420 ms standard |
| Photo develops (frames and tiles) | photo opacity; exposure layer opacity | 260 ms standard |
| Hang | transform of the flying clip; uniform image scale | 420 ms (0.2, 0, 0, 1), 18 ms stagger |
| Grid develop order | opacity per tile | 22 ms stagger, cap 520 ms |
| Dock arrives | opacity, translateY 12 → 0 | 240 ms at +300 ms |
| Callout, pills, snackbars | opacity, translateY / scale 0.98 → 1 | 240 ms |
| Sheets | translateY | 300 ms in (decelerate), 240 ms out |
| Search ready | AI circle scale 1 → 1.07 → 1 | 700 ms once |
| Ring done | arc + track opacity | hold 1.4 s, fade 600 ms |
| New chip / person | opacity, translateY 4 → 0 | 420 ms decelerate |

Everything is interruptible. A touch during the first-grid choreography completes it.

## 16. Performance (non-negotiable; CLAUDE.md "Performance rules")

### 16.1 Live progress updates in place

Live progress text updates in place: only the Text node that shows the number recomposes. Nothing around it moves, and the screen never recomposes as a whole.

- The ML runtime exposes `StateFlow<IndexProgress>`. The UI samples it at **≤ 4 Hz** (`sample(250.milliseconds)`) and quantizes it: understood count to tens, download to whole MB, fractions to 0.5%.
- Each number is a leaf: `@Composable fun LiveCount(value: () -> Int, slotDigits: Int)`. It reads the state inside, via `derivedStateOf { quantize(progress().understood) }`, and renders `BasicText` with `fontFeatureSettings = "tnum"` in a slot whose width is measured once with `TextMeasurer` for the largest value it can show (for example the total). A digit-count change can't shift the sentence.
- Sentences are composed once per **state** (waiting, downloading, understanding, paused, done). Progress never recomposes the sentence, the coverage row, the sheet or the screen.
- Bars and the ring read `() -> Float` in `drawWithCache` / `drawBehind`. A change invalidates draw only: no recomposition, no relayout. The dock never recomposes for progress.
- New chips and people are appended items in stable lists (`key = queryId` / `clusterId`). Their counts are `LiveCount` leaves.
- Verify with Layout Inspector recomposition counts: during understanding, the Search screen root, coverage row and chip row show 0 recompositions per second; only the `LiveCount` leaves recompose, at ≤ 4/s.

### 16.2 The rest of first run

- Welcome, access, sheets and panels are static compositions. State switches swap content once, with no timers driving recomposition.
- The grid uses `LazyVerticalGrid` with `key = mediaId` and `contentType = mediaType`. Reveal and ghost state are read in the tile's draw node (§6.4). The hang is one Canvas (§6.3). No `animate*AsState` per tile.
- Main thread: draws only. The permission result, MediaStore query, thumbnail loads, model downloads and file checks run on IO or the bounded pools.
- Motion is `graphicsLayer` transform and alpha, plus draw-phase values. No animated padding, size or offset in layout.
- The callout's 2.4 s timer is a single `LaunchedEffect` that writes one boolean.

### 16.3 Prototype self-audit (what was wrong, and what I fixed)

The founder's flicker report was right. The first prototype rebuilt `#searchBody.innerHTML` on every 100 ms tick. Fixed across the whole prototype:

1. **Search** rebuilt its container on every tick → static markup. Numbers write only their own text node (`node.data`), and only in the visible sentence variant.
2. **Notification shade** rebuilt on every tick → static. Digits and a `scaleX` bar are the only live parts.
3. **Sheets, system dialogs, access panels, choices list, pill and coverage** were built with `innerHTML` on open → static variants toggled with `hidden`. The script now contains no `innerHTML` at all.
4. **All grid** was rebuilt on every access change → built once at load; full, limited and Settings changes toggle `hidden`.
5. **Flyers** were created per grant and animated left/top/width/height/border-radius → eight pre-built flyers, a transform-only FLIP with a counter-scaled image.
6. **Develop** used `filter: brightness/saturate` → photo opacity plus an exposure layer's opacity.
7. **Ring** transitioned `stroke-dashoffset` and `stroke` colour → dashoffset is an attribute written at 4 Hz with no transition, and phases switch by fading separate arcs.
8. **Progress bars** animated `width` → `scaleX`.
9. **Buttons** transitioned `background-color` on press → an opacity wash on a pseudo-element.
10. **Status-bar and sparkle colour transitions** → removed, and an opacity swap of a second glyph.
11. **Hidden variants** were also written (10 writes/s measured) → visible variant only. Each live node now updates at ≤ 4/s.
12. **The count-up tween** (60 fps text writes) was removed, since it would break the 4 Hz text rule. Chip counts are quantized to tens.
13. **Fixed-width digit slots** (`min-width` in `ch`, right-aligned, tabular figures) so 999 → 1,000 doesn't move the words.

How it was checked, in the browser pane against the scripted end-to-end flow (welcome → grant → hang → consent → understanding → Search; limited → Show more → Allow all; denied → blocked → Settings → grant; returning → leave app → shade → Pause; upgrade; reinstall):

- A `MutationObserver` on the phone recorded **0 elements added and 0 removed** after load.
- Sampling `document.getAnimations()` keyframes found only `transform` and `opacity`, plus discrete `visibility` flips that take closed sheets out of hit-testing.
- `PerformanceObserver('layout-shift')` totalled 0.0001 over 5 s of live updates, caused by a section appearing, not by numbers changing. A live number's width was identical before and after.
- I could not toggle DevTools **paint flashing** from my browser tool. The performance-audit agent should run it on Search during understanding, on the shade, and on the hang.

## 17. Telemetry (local-first, enums and numbers only)

All events follow telemetry.md T4: no strings at record time, enum dimensions, bucketed values. No photo IDs, counts that could fingerprint a library, file names, places, names, queries, or the selection itself. Add `Onboarding` to the `screen` enum.

| Metric | Type | Dimensions | Purpose |
|---|---|---|---|
| `onboarding.step_viewed` | counter | step: welcome, access, welcome_back, ai_search, ai_faces, notif_preprompt, privacy | Funnel |
| `onboarding.action` | counter | step × action: primary, not_now, privacy_link, start_fresh, keep_settings | Funnel and skip rate |
| `onboarding.segment_us` | histogram | segment: launch_to_welcome, welcome_to_access, access_to_result | Time per step |
| `permission.prompt_shown` | counter | kind: first, more, after_rationale | |
| `permission.result` | counter | tier: api34plus, api33, api32minus × result: full, partial, denied, blocked, keep | Access mix |
| `permission.result_on_resume` | counter | result | Returns from Settings |
| `permission.scope_change` | counter | from × to (none/partial/full) | Detected in `onResume` |
| `permission.partial_bucket` | gauge | 1–9, 10–99, 100–999, 1000+ | Selection size, bucketed |
| `permission.card_shown` | counter | dismiss_count: 0, 1, 2 | Access card reached the end of the grid |
| `permission.card_action` | counter | action: allow_all, not_now × dismiss_count: 0, 1, 2 | Card engagement |
| `permission.card_outcome` | counter | result: full, partial, keep, settings, no_dialog | What the system returned after Allow all photos |
| `first_grid.first_frame_us` | histogram | direction | Dismiss → first All frame |
| `first_grid.first_tile_us` | histogram | direction | Dismiss → first developed tile |
| `first_grid.viewport_complete_us` | histogram | direction × library_size_bucket | The headline number |
| `first_grid.hang` | counter | outcome: completed, skipped_slow, finished_by_touch, reduced_motion | Is the theatre ever in the way? |
| `first_grid.tile_shimmer` | counter | source: local, sd, saf | Tiles slower than 600 ms |
| `ai.invite` | counter | outcome: shown, setup, not_now, ignored, deferred_busy | |
| `ai.consent` | counter | feature: search, faces × choice: on, on_mobile_data, off, later | Consent mix. Faces dims carry no identity data |
| `ai.pack_download` | counter | pack: search, faces × outcome: started, completed, waiting_wifi, waiting_offline, waiting_storage, failed_network, failed_verify, resumed | |
| `ai.pack_download_s` | histogram | pack × network: unmetered, metered | |
| `index.coverage_milestone` | counter | pct: 25, 50, 75, 100 | |
| `index.search_ready_s` | histogram | library_size_bucket | Consent → search ready |
| `index.paused` | counter | reason: user, thermal, saver, battery, charging_only, storage | |
| `index.finish_now` | counter | outcome: started, refused_not_charging | |
| `notification.preprompt` | counter | outcome: continue, not_now | Shared with `notifications.md` |
| `ui.ready_pill` | counter | kind: search_ready, all_ready, morning_note × outcome: shown, tapped, expired | |
| `startup.variant` | counter | variant: first_run, returning, upgrade, reinstall_restored, revoked | |

The prototype logs these names with `console.debug` so the funnel can be traced by hand.

## 18. Directions and recommendation

**Welcome:** A Salon wall (recommended) · B Lights up · C Contact sheet. **AI awakening:** A Ring (recommended) · B Status line · C Morning note. Compare them live in `directions.html`.

- **A + A because the brand moment and the product moment are the same object.** The empty wall is a promise, and the person's own photos keep it within a second. Granting access becomes a physical event with continuity (frame → tile), which is the spec's signature, not a screen swap. It costs nothing in speed: the hang overlays a grid that is already laid out and touchable, it starts only if the thumbnails are ready, and any touch ends it.
- **The ring because the indicator and the payoff share a place.** It's a progress ring that doubles as the feature's door: ambient, never over a photo, it gives way to chips that prove what was learned, and it disappears when its job is done.
- **Keep from the others:** B's single light sweep at launch; C's fixed grid geometry before pixels; C's morning note as the overnight ending.
- **Why not B or C as primary:** B (welcome) is fast and restrained but forgettable, and its sweep reveal says nothing about the person's photos. C (welcome) shifts when real date sections replace the generic ones, and unexposed tiles before any permission read as loading. B (AI) puts AI chrome on the photo surface. C (AI) is silent through the whole first session.

## 19. Open items

1. **Limited-access card copy:** the chosen copy is the current design; the alternates in §7 are kept for a copy test.
2. **Sizes:** verify the face pack (about 40 MB) and whether OCR ships in the APK or with the search pack. Show manifest sizes at runtime.
4. **Android 14 limited re-prompt wording and auto-block behaviour** **[verify]**.
5. **`motion.md`:** replace the starting durations in §15 with its curves and springs when it lands.
6. **App icon:** the mark slot (40dp, r12) and the splash icon slot are reserved; nothing ships until the icon exists.
