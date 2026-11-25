# Viewer details: the photo's story

Status: design spec, 9 October 2026. Prototype: `design/explorations/details/index.html` (directions A/B/C, 8 photo scenarios, all 8 AI-info states, Pearl and Umber night, reduced motion).
Reads with: `docs/spec.md` §09 Viewer, `docs/research/viewer-editor.md`, `docs/research/search-people.md`, `docs/research/ai-image-provenance.md`, `docs/design-system.md`, `design/explorations/tokens.css`.
Units: 1 dp in this doc equals 1 CSS px in the prototype. Type roles are `LumaTypography` roles. Colour names are `LumaColors` roles.

## 1. Intent

Swiping up on a photo should feel like asking someone who was there. The first screen answers *when, where, who and with what*, in words a person would use. Every fact is labelled with where it came from, and missing facts are named rather than invented. Depth (EXIF, provenance evidence, edit recipe, paths) is always one tap away and never in the way.

Three rules govern every line:

1. **Honest source.** A date is "Taken", "Added", "From file name", "Created" or "Reported by Drive". Gallery never shows a time it doesn't have, never turns a day-only date into 12:00 am, and never calls an added date "taken".
2. **Evidence, not verdicts.** People and things are "recognised on this phone" and correctable. AI info shows signals and their strength. It never says "Not AI" or "Real".
3. **Nothing leaves the phone.** The map is drawn locally, place names come from an on-device gazetteer, and the only network actions are ones the user starts (Open in Maps, Check with Google/OpenAI, Download original for a cloud file), each labelled with what it sends.

## 2. Directions explored

| | A. Story (recommended) | B. Ledger | C. Margin notes |
|---|---|---|---|
| Shape | Photo lifts to a held print (288 dp wide) at the top; a sheet opens with a fact-built sentence, an honest date line and a three-line camera spec; visual sections (place, people, things) then quiet expandable rows | Full-height grouped key/value tables; photo shrinks to a 72 dp thumbnail in the header | Photo stays full size; labels attach to faces and things on the photo; a caption card rises with the essentials; All details opens B |
| Strength | Reads like a caption; photo stays visible; corrections and actions feel like actions | Fastest scan for photographers; survives large font scales | Most magical in a demo; evidence points straight at its subject |
| Weakness | Two scroll regions to tune (print parallax and sheet) | Opens with a database, not a story; corrections become table rows | Labels cover what you came to look at; crowded on group photos and screenshots; hard for TalkBack |
| Verdict | **Ship** | Use as the layout of A's expanded "File and camera" row, and as A's layout at font scale ≥ 1.8 or in landscape on phones | Borrow one idea: in A, selecting a person or thing outlines it on the print |

**Why A.** The brief asks that the app "knows the photo deeply and tells its story beautifully, not a dump of EXIF". A is the only direction whose first readable line is a story, and the only one that keeps the photograph present while you read about it. B's density is kept as the depth layer, and C's spatial evidence is kept as the "Show in photo" interaction, so nothing good is thrown away.

## 3. Entry, exit and gestures

| Input | Result |
|---|---|
| Swipe up on the photo at fit scale (from anywhere on the image) | Details opens, tracking the finger. Progress `p = clamp(-dy / 420dp)`. Release: open if fling velocity < -0.3 dp/ms (upward), close if > 0.3, else open when `p > 0.35`. |
| Tap the date in the top bar | Opens details (spring). Spec research: "the date is tappable for metadata". |
| More › Details | Opens details. |
| Swipe up while zoomed in | Pans the image. Details only opens at fit scale, so studying a face never opens a sheet. |
| Swipe down on the print or the grabber, with the sheet at scroll 0 | Closes, tracking the finger. |
| Tap the print | Closes details (returns to the photo). |
| System Back / predictive back | Closes details first, then leaves the viewer. Predictive back previews the print growing back to fit. |
| Horizontal swipe while details is open | Nothing. Paging is disabled while open; it would change the story under the reader. Next/previous remain as accessibility actions that change photo and keep details open. |

The viewer's Back, Share, Edit, Favourite and More chrome fades out over the first 45% of the gesture (`alpha = 1 - 2.2p`) and stops receiving input at `p > 0.4`.

## 4. Layout (direction A, Pixel 9, 412 × 915 dp)

```
 0 ┌──────────────────────────────┐ status bar 36
44 │      ┌──────────────┐        │ print: x 62, w 288, h = w / aspect (3:4 → 384), radius 16
   │      │    photo     │        │  max height 384; wider photos centre vertically in the 44–428 band
   │      │  (held print)│        │
428│      └──────────────┘        │
444├──────────────────────────────┤ sheet top, radius 24 (top corners), surfaceRaised
   │            ───               │ grabber 32 × 4, 8 from top, 16 below
   │  [banner if any]             │ 0 / 24 side margin, 18 below
   │  Saturday evening on         │ headline (serif 26/32), max 3 lines, balanced wrap
   │  Baga Beach                  │
   │  With Asha and one person…   │ body 14/20 contentSecondary, 6 above
   │  [AI line if positive]       │ 14 above, sand container, radius 14, padding 12/14
   │  (Taken) 6:27 pm, Sat 24 Aug │ when row: 18 above; tag + title 18/24 serif; chevron 20
   │      From the camera's clock │ caption 12/16 contentSecondary
   │  Pixel 9, main camera        │ spec: 14 above; body 14/20, tabular figures, 3 lines max
   │  25 mm equiv., ƒ/1.68, …     │
   │  12.2 MP, 3.8 MB, JPEG …     │
   │                              │
   │  ◎ Place                     │ section header: 28 above, 32 high, icon 20 + 10 gap, control 15/20
   │  ┌────────────────────────┐  │ map 148 high, 24 side margin, radius 16
   │  └────────────────────────┘  │
   │  coords. accuracy. note      │ caption, 8 above
   │  Remove location from…  [==] │ switch row, 14 above
   │  (Open in Maps) (Edit…)      │ chip buttons 36 high (48 target), 8 gap
   │  ◎ People          2 found   │
   │  (●)(●)(+)                   │ 60 dp faces, 72 dp columns, 16 gap, name 13/16 + status 12/16
   │  ◎ In this photo             │ chips 36 high, outline boundary, 8 gap; evidence caption
   │  ─ rows ─────────────────    │ 64 min height, 12/24 padding, divider between rows
   │  Similar and copies       ⌄  │
   │  Where it lives           ⌄  │
   │  Edits                    ⌄  │
   │  AI info        [tier]    ⌄  │
   │  File and camera          ⌄  │
   │  Everything here was read…   │ caption, 28 above, 48 bottom padding + nav inset
   └──────────────────────────────┘
```

- **Scrolling.** The sheet scrolls; the print moves up with it 1:1 (it is part of the reading flow, not a pinned header). When the sheet has scrolled 330–390 dp, a compact top bar fades in: 92 dp including the status bar, `surfaceRaised`, 1 dp `divider` bottom edge, Back (48 dp) and the headline in title 18/24, one line, ellipsised.
- **Wide and tall photos.** The print keeps the source aspect ratio, never crops. Width 288 dp, height capped at 384 dp (so very tall images narrow to keep 384), panoramas wider than 2.4:1 render at full sheet width (364 dp) and 24 dp margins.
- **Landscape phone, foldable unfolded, tablet (≥ 600 dp wide).** Two panes: photo at fit on the left (60%), details on the right (40%, min 360 dp) as a side sheet with the same content; no lifting. B's ledger layout is used for the File and camera group.
- **Font scale.** At 1.3 the layout holds (headline 3 lines max, then ellipsis with the full text in the content description). At ≥ 1.8 the print shrinks to 160 dp wide and the people row wraps to two columns; the ledger layout (B) is used for every expanded row.

## 5. Content model and copy

Each block below lists data source, copy pattern and every degraded state. Exact strings are in sentence case, no exclamation marks, numbers in the user's locale.

### 5.1 Story sentence (headline)

Built from facts only; no generative model writes it (it must be reproducible and never hallucinate).

| Facts available | Pattern | Example |
|---|---|---|
| Taken date with time + place | `{Weekday} {part of day} on/in {place}` | Saturday evening on Baga Beach |
| Taken date with time, no place | `{Weekday} {part of day}` | Saturday evening |
| Date only (no time) | `{Weekday}, {d MMM yyyy}` | Saturday, 24 Aug 2026 |
| Screenshot | `Screenshot from {app label}` (from file name) or `Screenshot` | Screenshot from IndiGo |
| Messaging app, no capture date | `Saved from {app}` (from folder) | Saved from WhatsApp |
| Download, no capture date | `Saved to Downloads` | |
| Gallery generation | `{Outfit name}, studio preview` | Beach evening, studio preview |
| Cloud/remote | as above, from provider-reported facts | Thursday evening in Bengaluru |

Part of day uses the photo's local time: 5:00–11:59 morning, 12:00–16:59 afternoon, 17:00–20:59 evening, 21:00–4:59 night. "on" for beaches, islands and streets; "in" for cities and regions (gazetteer feature class).

Second line (`story-with`, body 14/20, contentSecondary):

- People: "With Asha", "With Asha and Kabir", "With Asha and one person you haven't named", "With Asha and 3 others". Named people are links (accent, Medium) that select that person (§5.5).
- No people, screenshot with OCR: "Contains text you can copy or search".
- Download/messaging: "Added on Sunday afternoon" / "Arrived on Tuesday night".
- Generated: "Made from 3 of your wardrobe items. View source items".
- Cloud: "From your Drive folder Trips".

### 5.2 AI line (positive provenance only)

Shown under the second line only for `AI_VERIFIED`, `AI_EDITED`, `AI_LUMA`, `AI_WATERMARK_USER`, `AI_TAGGED`. Sand container (`accentContainer`), radius 14, padding 12/14, sparkle 20 dp in accent, title control 14/20 Medium, subtitle caption on `contentSecondaryOnTint`. Tapping scrolls to and expands the AI info row. `CAMERA_CREDENTIALED`, `SIGNED_UNTRUSTED` and `NO_SIGNALS` never appear here (they are not claims about AI; promoting them would read as a verdict).

### 5.3 When

Row: tag pill + time (title 18/24 serif, lining figures) + chevron; caption below with the source sentence. Tag pill: Badge 11/14 Medium, padding 3/8, radius pill; solid sand for trusted sources (Taken, Created), outline (`outline` 1 dp) for fallbacks (Added, From file name, Reported by Drive) so a fallback is visible without colour.

| Source (precedence) | Tag | Caption | Flag note (shown below, 2 dp accent left rule) |
|---|---|---|---|
| EXIF `DateTimeOriginal` + `OffsetTimeOriginal` | Taken | From the camera's clock, {zone name} (UTC+5:30) | none |
| EXIF `DateTimeOriginal`, no offset | Taken | From the camera's clock. Time zone not recorded. | none; time shown without zone |
| Signed C2PA timestamp (no EXIF) | Created | From signed Content Credentials | none |
| Gallery DB (`generated_render.created_at`) | Created | Recorded by Gallery when the preview was saved | none |
| XMP `CreateDate` / video `creation_time` | Taken | From the file's metadata | none |
| File name pattern (`IMG_20260824_…`, `Screenshot_20260821-071402`) | From file name | {format} files carry no capture date. Gallery read it from the file name. | If the name has no time: date only, caption "Time unknown". |
| Provider-reported (SAF `COLUMN_LAST_MODIFIED`, Drive) | Reported by Drive | Reported by Drive. Gallery will check it against the file. | |
| MediaStore `DATE_ADDED` | Added | When it arrived on this phone, not when it was taken. | This file has no capture date. Messaging apps usually remove it when sending. |
| User override (Gallery DB) | Set by you | You set this on {date}. Original: {original or "none"}. | |

Expanded rows (key/value, 112 dp key column): Taken, Source (with field name, e.g. "Camera clock (EXIF DateTimeOriginal)"), Time zone, Added, Modified, and "Last seen" for offline sources. Action chip: "Adjust date and time" (or "Set date taken" when none exists). Helper caption: "Gallery keeps your change in its own records. The file isn't rewritten unless you choose Write to file." Write to file is an advanced action in the adjust sheet, gated on write permission (`MediaStore.createWriteRequest`).

Below the source caption, a quiet outline chip **Show in All** (grid glyph) returns to the library timeline with this photo at the viewer-return line and its neighbours around it; the floating day pill names the section. It is absent when the photo has no All row (a Locked photo, or a folder excluded from All), because a dead jump is worse than no control. If the photo disappears between reading and landing, All says "That photo isn't in All." rather than moving somewhere unrelated. Implementation contract: [all.md § Show in All](../features/all.md#25-november-2026--show-in-all).

Never: show seconds in the summary; show a time for a date-only source; show "12:00 am"; show the device's current zone for a photo whose offset is unknown (show no zone instead).

### 5.4 Camera spec (three lines max)

1. **Device** (Medium) + module: "Pixel 9, main camera", "Screenshot on this phone", "Flat-lay preview, OpenRouter with Gemini 3 Pro Image".
2. **Exposure:** "25 mm equiv., ƒ/1.68, 1/1250 s, ISO 45" (35 mm equivalent from `FocalLengthIn35mmFilm`, else computed from sensor crop when known; omit the term when unknown, never guess).
3. **File:** "12.2 MP, 3.8 MB, JPEG with Ultra HDR". Format names: JPEG, HEIF, AVIF, PNG, WebP, DNG (RAW), "RAW + JPEG pair" when paired by content check.

Missing data replaces lines with one plain sentence: "No camera information. WhatsApp removes it when sending." / "Camera details load with the original." / "No camera information" (downloads).

### 5.5 Place

Shown when the file has GPS (or the user set a location). Order: map, coordinates caption, share-copy switch, actions.

- **Map thumbnail (new component `LumaPlaceMap`, flagged).** 148 dp high, full width minus 48, radius 16. Rendered on device from a bundled low-zoom vector basemap (coastlines, water, major roads; tiles to zoom 12 for the user's regions are an open decision §11). Pin: 14 dp accent dot with a 3 dp `surfaceRaised` ring and a 44 dp accent halo at 12% (16% dark). Label card bottom-left: surface, radius 12, padding 8/12, place name (control 14/18 Medium) + region (caption). Tap = Open in Maps. No network tile fetch, ever.
- **Coordinates caption:** "15.5553° N, 73.7517° E. Within 12 m, GPS from the camera. The map is drawn on your phone; nothing is looked up online." Accuracy from `GPSHPositioningError` when present, else "Accuracy not recorded".
- **Place name:** from a bundled offline gazetteer (city/locality level). Never from Android `Geocoder` (it may use the network).
- **Switch "Remove location from shared copies".** Default comes from Settings › Sharing › Remove location (default on). Caption on: "On for this photo. Shared copies leave out where it was taken." Off: "Off for this photo. Shared copies include the location." This is a per-photo override stored in the Gallery DB; it never edits the file. The share sheet's Private share (spec §11) reads the same value.
- **Actions:** "Open in Maps" (hands a `geo:` URI to the user's maps app; that app may go online), "Edit location" (sets a Gallery-side override; "Write to file" is an advanced option as with dates).
- **No location:** the section is omitted and one combined quiet line appears after the visual sections: "No location. Screenshots don't record one." / "No location. WhatsApp removes it when sending." / "Location loads with the original." / "No location found in the readable part."
- **Privacy:** the map and coordinates are hidden under "Show location" when the photo is opened from a shared album view or from a Private share preview.

### 5.6 People

60 dp circular face crops (`LumaPersonAvatar`), 72 dp columns, 16 gap, horizontal scroll if needed. Name (13/16 Medium) + status (caption): "Named", "Who is this?", "Added by you" (manual tag, no face vector).

- **First tap** selects the person: their face gets a 2 dp ivory outline on the print (C's idea, `face-ring`), the avatar gets a 2 dp accent ring, and if the sheet is scrolled more than 40 dp it scrolls to top so the print is visible. TalkBack announces "Asha, outlined in the photo".
- **Second tap** opens the correction sheet (`LumaBottomSheet`):
  - Named person: title "Is this Asha?", subtitle "Corrections stay on this phone and survive model updates.", 88 dp face crop, then options: "Yes, it's Asha" (Helps Gallery recognise her more reliably), "It's someone else…" (Choose a name or create a new person), "Not Asha, leave unnamed" (Gallery won't suggest Asha for this face again), "Open Asha's photos" (412 photos).
  - Unnamed face: "Who is this?" with "Name this person", "Same as someone you've named…", "Someone I don't know" (Stop asking about this face), "Not a face" (A poster, statue or pattern).
- **Tag** (dashed-outline avatar with +): "Tag someone Gallery missed" sheet; adds a manual membership marked "Added by you", which clustering never overwrites (search-people.md, creative combination 3).
- Results: snackbar "Asha removed from this face. Other photos update in the background." with Undo (6 s). Commits locally at once; re-clustering is async (search-people.md performance contract).
- **States:** not indexed yet: panel "People appear once Gallery scans this photo. 4,200 of 8,240 photos scanned for people." + 4 dp bar + "Index this photo for search" (enqueues one Visual item for this asset; it does not scan faces). "Photos understood" is reserved for the canonical Visual coverage shown in Search, Settings and the notification. Face recognition off: section omitted, one line "Face grouping is off. Turn on in Settings › People." Corrupt: "Gallery couldn't analyse this photo because part of the file is missing." Remote: "People appear after the original is downloaded and scanned on this phone." Video without indexed frames: no People section at all. No faces: omitted; folded into the quiet missing line ("No people found.") only for camera photos, never for screenshots or generated images.
- Never: infer relationships, age, emotion or any sensitive attribute; show a confidence percentage.

### 5.7 In this photo (things and text)

- **Chips** for detected things (max 6, highest-confidence first, then "+3"), 36 dp high, 1 dp `outline`. Selecting a chip outlines the object on the print with a dashed 1.5 dp ivory box; a second tap runs a search for that concept. Evidence caption: "Recognised on this phone. Tap one to see where it is, then find more like it."
- **Text (OCR):** quoted block on `canvas`, radius 12, padding 12/14, 14/22 with tabular figures, first 3 lines. Sensitive-looking spans (booking codes, card numbers, emails, phone numbers) get a soft accent mark; below: "Looks like it includes a booking code. Share safely can hide it." with a Share safely link. Actions: "Copy text" (copies the whole recognised text), "Select text" (enters on-photo text selection).
- Generated images use the title "Items in this preview" and list the source items, linking each.
- Absent: section omitted.

### 5.8 Rows (progressive depth)

Each row: 24 dp icon (contentSecondary), title control 15/20 Medium, one-line summary body contentSecondary, trailing optional tier badge and chevron (rotates 180° when open). Expanding animates `grid-template-rows` 0fr→1fr over 240 ms standard easing; content is indented 64 dp to align with the title.

| Row | Summary | Expanded |
|---|---|---|
| Similar and copies | "4 shots from the same minute. 1 exact copy in Downloads" | 56 dp thumbs (current one has the selection stroke), "Compare", "Review copies". Caption: "Similar means it looks alike. Exact copy means the bytes match. Only exact copies are offered for cleanup." Omitted when there are neither. |
| Where it lives | "Camera, and in 2 collections" | Folder + storage path; Collections list; "Open folder", "Add to collection". Offline: storage reads "SD card (not connected)". |
| Edits | "Edited in Gallery on 25 Aug, 3 changes" / "Not edited" / "Showing the original. Edits kept." | Recipe steps with time (8 dp accent dot per step; struck through and outline dot when reverted). Caption: "The original file is unchanged. Other apps see the original; Gallery shows this version." Exported copies line with Open. Actions: "Revert to original" ⇄ "Reapply edits", "Open in editor". Not edited: "Edits you make in Gallery are kept as a recipe. The original file stays untouched." |
| AI info | the state title (§6) | Body, evidence list with tier badges, checked-at line, hand-off actions. |
| File and camera | file name | Full ledger: Name, Format, Size (with bytes), Resolution (with MP), Colour, Camera, Lens, Aperture, Shutter, ISO, Exposure, Flash, White balance, Orientation, Path, and for generated images Made with and Request. "Copy all details". |

**Revert** is non-destructive: it sets the active recipe to none, keeps the recipe in history and shows snackbar "Showing the original. Edits kept." with Undo; the row then offers "Reapply edits". Exported copies are never touched by revert. When the source is unavailable (SD card out) revert and editor are disabled with the caption "Reconnect the SD card to revert or change edits."

Footer caption: "Everything here was read or worked out on this phone." For cloud items: "Some details were reported by Drive."

## 6. AI info states

Precedence and stored states follow `ai-image-provenance.md` §6.1. Row icon: sparkle (AI states and No signals), seal-check (camera credentials), seal-question (signed, unverified). Tier badge (Badge 11/14 Medium, radius 6): "Verified" and "Recorded" on sand; "Tagged", "Unverified", "You checked", "Checked" as outline badges.

| State | Header AI line | Row title | Body | Evidence rows (tier) | Actions |
|---|---|---|---|---|---|
| `AI_VERIFIED` | Made with AI / Content Credentials from {issuer}, signature valid | Made with AI | Tool: {generator}. Signed {date, time}. | Content Credentials (C2PA): Signed by {issuer}, valid, signer trusted (Verified); Digital source type: trainedAlgorithmicMedia (Verified) | none |
| `AI_EDITED` | Edited with AI / {tool} changed parts of this photo | Edited with AI | Content Credentials from {issuer}, signature valid. See the edits recorded in the file below. | C2PA (Verified); Recorded action: {action}, {n} regions (Verified) | none |
| `AI_LUMA` | Generated in Gallery / {provider}, {model}, {date} | Generated in Gallery | Recorded by Gallery, not stored in the file. After you share it, only the provider's own signals can identify it. | Gallery's record: Request {time}, {n} item cutouts (Recorded); Signals from the provider: {found / None found in the returned file} (Checked) | none |
| `AI_WATERMARK_USER` | SynthID watermark found / You checked with {service} on {date} | SynthID watermark found | Gallery can't verify this itself. It records what you told it. | SynthID ({service}): Found, reported by you (You checked); Content Credentials: None (Checked) | none |
| `AI_TAGGED` | Labelled as AI-generated / By the file's metadata, which isn't signed | Labelled as AI-generated | {Field} says {value}. Metadata can be edited by anyone, so treat this as a label, not proof. | IPTC digital source type: {value} (Tagged); Content Credentials: None (Checked) | Check with Google…, Check with OpenAI… |
| `CAMERA_CREDENTIALED` | (not shown) | Captured by {device} | The camera signed this photo when it was taken. | C2PA: Signed by {camera}, valid, trusted (Verified); Recorded actions: Capture only (Verified) | none |
| `SIGNED_UNTRUSTED` | (not shown) | Has Content Credentials | The certificate isn't on Gallery's trust list, so its claims can't be confirmed. The claims are listed below as written. (Validation failures say what failed: "The signature doesn't match the file; it may have been edited after signing.") | C2PA: Signature intact, signer "{name}" not trusted (Unverified); Claimed tool (Unverified) | Check with Google…, Check with OpenAI… |
| `NO_SIGNALS` | (not shown) | No AI information found | This doesn't mean it's real or unedited. Screenshots, edits and shared copies often lose this information. A watermark check needs Google or OpenAI. | Content Credentials: None in this file (Checked); Metadata labels: None (Checked) | Check with Google…, Check with OpenAI… |

Checked-at line (caption): "Checked on this phone on {date} (reader {ver}, trust list {month year})."

**Hand-off sheet "Check with Google".** Body: "Gallery will open SynthID Detector in your browser. You upload this photo there yourself, so Google receives a copy. Gallery doesn't send anything and can't see the result." Options: "Open SynthID Detector" (synthid.com, daily upload limit applies), "Share to Gemini instead" (Ask Gemini whether it has a SynthID watermark), "Cancel". OpenAI variant: "Open OpenAI Verify" (Research preview, needs an OpenAI account). On return to Gallery, a sheet asks "What did {service} say?": "Watermark found", "No watermark found" (Saved as a note. It doesn't prove the photo isn't AI.), "I didn't check". Found sets `AI_WATERMARK_USER`; not found stores the note ("You checked with Google on 9 Oct 2026: no watermark found.") and leaves the state unchanged. Gallery never automates the upload (terms and privacy, provenance §2).

Banned copy: "Not AI", "Real photo", "Authentic", "Safe", any percentage (the optional classifier, if ever shipped, uses words only and the lowest tier).

## 7. Whole-surface states

| State | Treatment |
|---|---|
| Loading | Catalog facts render immediately (they are in Room). If EXIF/provenance read for this asset takes > 120 ms, the spec line and rows show skeletons matching their line heights (single `LumaShimmerClock`, static under reduced motion). The headline never shows a skeleton: it renders from what is known and updates once (crossfade 180 ms). |
| Partial (index not reached) | People panel with scan coverage and "Index this photo for search" (§5.6). Rows still work. |
| Missing metadata | Each block degrades to one plain sentence (see §5). Empty visual sections are omitted; their reasons combine into one quiet line after the visual sections. |
| Corrupt or truncated file | Banner (surface, 1 dp divider ring, radius 16, warn icon): **"Gallery can't fully open this photo"** / "The file ends early: 1.1 MB of the 3.6 MB it declares. It may still be copying, or a copy was interrupted. Gallery hasn't changed it." Actions: "Try again", "Open with…", "Show in folder". Whatever EXIF is intact is shown, tagged by source ("Read from the intact start of the file"). Analysis sections show "Gallery couldn't analyse this photo because part of the file is missing." |
| SD card or source not connected | Banner **"SD card not connected"** / "Showing details Gallery saved when it last saw this photo, 2 days ago. Reconnect the card to edit, share or move it." Action "Sources" (`gallery://sources`). The print dims to 55% opacity (75% at p = 1). Edit, revert, open folder, edit location and date adjust are disabled with reasons. When the card returns, the banner disappears without user action. |
| Remote-only (SAF/cloud, preview only) | Banner **"Stored in Drive"** / "Only a preview is on this phone. Camera, location and AI details load when Drive downloads the original (4.2 MB)." Action "Download original". Provider-reported values are tagged "Reported by Drive". |
| Permission reduced (selected-photos access) | Photos not granted are not shown in the viewer at all; if access is revoked while details is open, the sheet closes with snackbar "Gallery can no longer see this photo." |
| File changed outside Gallery | Recipe fingerprint mismatch: Edits row reads "The file changed outside Gallery. Edits are paused." with "Review" (open editor with old recipe vs. new file). |
| Deleted while open | Sheet closes, viewer moves to the neighbour, snackbar "Moved to Trash by another app." |
| Generated (AI_LUMA) | AI line in header; "Created" tag; source items linked; no Place/People sections. |

## 8. Tokens and components

Existing: `LumaBottomSheet` (correction, hand-off, tag sheets), `LumaPersonAvatar`, `LumaChip` (things, 36 dp with 48 dp target), secondary button (chip buttons), `LumaSwitch`, `LumaSnackbar` (Undo), `LumaSkeleton`, `LumaStatePanel` (banners use its "unavailable" and "error" kinds), `LumaIcon` glyphs: Pin, People, Eye, Folder, History, Copies, Sparkle, File, Chevron, Plus, Close, Swap, SD, Cloud, External.

New (flagged):

| Component | Notes |
|---|---|
| `LumaDetailsSheet` | The lifted-print container: shared-element print with `lumaSharedMedia`, drag progress state hoisted, scroll-linked print offset, compact top bar. |
| `LumaSourceTag` | Pill with solid (trusted) and outline (fallback) variants; announces "Date source: taken by camera" etc. |
| `LumaPlaceMap` | Offline vector map thumbnail with pin and label card. |
| `LumaFactRow` | Expandable row (icon, title, summary, trailing badge, chevron, animated body). |
| `LumaEvidenceBadge` | Tier badge (Verified, Recorded, Tagged, Unverified, You checked, Checked). |
| `LumaRecipeSteps` | Edit recipe list with active/reverted styles. |
| Glyphs | Seal-check and seal-question (camera credentials, signed-unverified). |

Colour roles: sheet `surfaceRaised`; print shadow (light only) warm `rgba(70,45,20,.45)` at 18/40 dp, dark uses 1 dp `edgeHighlight` instead; sand containers `accentContainer` with `contentSecondaryOnTint` captions; chip and outline-button boundaries `outline` (3:1); dividers `divider` (decorative). No new colours.

## 9. Motion and haptics

| Moment | Spec | Reduced motion |
|---|---|---|
| Open/close | Spring, damping ratio 1, stiffness 380 (shared bounds token). Print interpolates translate and scale from fit to the print rect; corner radius 0 → 16 dp; sheet translates from +520 dp; sheet alpha `min(1, 2p)`. Follows the finger 1:1 during drag. | 120 ms crossfade between viewer and details; print jumps to its rect. |
| Section expand | 240 ms standard easing on height; chevron rotates. | Instant. |
| Person/thing outline | 180 ms fade in of the outline on the print. | Instant. |
| Compact top bar | Alpha mapped to scroll (330–390 dp), no timer. | Same (scroll-linked, not animated). |
| Revert | Print crossfades from edited to original render, 180 ms. | Instant swap. |
| Haptics | `SEGMENT_TICK` when the drag crosses the open threshold (0.35); `CONFIRM` on correction commit; none on scroll. | Unchanged (haptics follow the haptics setting, not motion). |

Performance: the print is a `graphicsLayer` transform of the already-decoded viewer bitmap (no re-decode); progress is read in layout/draw only; sections are a `LazyColumn` with stable keys; the map thumbnail is rasterised once per photo and cached.

Compose rules from the performance audit (docs/architecture/performance-audit.md):

- **The open progress `p` is a `Float` state read only in lambdas.** The print reads it in `graphicsLayer { }` (translation, scale, shape, shadow elevation), the sheet in `Modifier.offset { }` and `graphicsLayer { alpha }`, the viewer chrome in `graphicsLayer { alpha }`. Nothing reads `p` in composition, so a drag or the spring never recomposes. Thresholds such as the "Swipe down" hint text and `pointerEvents` use `derivedStateOf { p > 0.5f }`, which recomposes once per crossing, not per frame.
- **Do not broadcast `p` through a CompositionLocal or a parent parameter.** The prototype used to set `--p` on the whole phone, which restyled every descendant per frame; only the four consumers read it now. The same applies in Compose: pass `() -> Float` to the print, the sheet, the annotation layer and the caption card only.
- **Toggling a row or a switch changes that row only.** Section expansion is `animateContentSize()` on the tapped row (layout animation, allowed because it is not during scroll or drag). Switch thumbs move with `offset { }` and scale with `graphicsLayer`. "Leave out location", "Revert" and "Saved: watermark found" update their own row state; the sheet is never rebuilt, and focus and scroll position survive.
- **Section items are keyed by section id** (`when`, `place`, `people`, `things`, `text`, `rows`) with a `contentType` per section kind.

## 10. Accessibility

- **TalkBack order:** Back, headline, second line (links as separate items), AI line, When (button, "Expand date details"), camera spec (one item), Place (map as button "Baga Beach, Goa, India. Open in Maps"), coordinates, switch, actions, People (each face: "Asha. Named. Double-tap to outline in photo. Actions available: correct, open photos"), Tag, things chips, text block, rows (each "Edits, Edited in Gallery on 25 Aug, 3 changes, collapsed, button"), footer.
- Custom accessibility actions on faces: "Show in photo", "Correct", "Open photos". On rows: Expand/Collapse. On the sheet: "Close details".
- The print exposes the photo's existing content description plus "Details open".
- All targets ≥ 48 dp (chips and chip buttons are 36 dp visual inside 48 dp touch).
- Source tags are text, never colour alone; fallback tags differ by fill and outline.
- Font scale 1.3–2.0: see §4; nothing truncates without the full text in the content description.
- Contrast: all text pairs use roles already asserted in `ContrastTest` (secondary on surfaceRaised ≥ 4.64:1 light, 5.52:1 dark; on-tint on sand 4.52:1).
- Keyboard and switch access: Tab order as TalkBack; Enter toggles rows; Esc closes sheets then details.

## 11. Deep links and intents

| Link | Opens |
|---|---|
| `gallery://viewer/{mediaId}/details` | Viewer with details open (used from Search results "Why this matched" and from notifications). |
| `gallery://viewer/{mediaId}/details#ai` | Details scrolled to AI info, expanded. |
| `gallery://viewer/{mediaId}/details#edits` | Details scrolled to Edits. |
| `gallery://person/{personId}` | Person page (Open Asha's photos). |
| `gallery://review/copies?seed={mediaId}` | Review copies (spec §21). |
| `gallery://sources` | Sources and recovery (spec §18). |
| `geo:{lat},{lng}?q={lat},{lng}` | External maps app (user-initiated). |
| `https://synthid.com` / OpenAI Verify | Browser, user-initiated hand-off. |

Deep links are internal routes (navigation graph); the exported intent filter accepts only `viewer` and `details` routes and validates `mediaId` against the catalog, so an outside app can't open a sheet for a photo Gallery doesn't show.

## 12. Edge cases checklist

- RAW + JPEG pair: spec line "RAW + JPEG pair"; File row lists both files; edits apply to the JPEG preview unless RAW development is on.
- Embedded RAW preview: "Showing the embedded preview, 1616 × 1080" in the File row.
- Motion photo: spec line adds "Motion photo, 1.8 s"; File row lists the video track.
- Burst: Similar row reads "Burst of 12. Cover shown." with "Show all".
- Video: when/where/camera as photo; spec line "4K, 30 fps, 1 min 12 s, HEVC"; File row codec and bitrate; no People row unless indexed frames exist.
- Huge panorama / 200 MP: "200 MP, 48.2 MB" with "Showing a reduced preview; zoom loads detail."
- Mirrored EXIF orientation: File row "Stored mirrored, shown corrected".
- Clock wrong (taken date in the future or before 1990 with a modern camera): flag note "This date looks wrong: the camera's clock may not have been set." with "Adjust date and time".
- Time-zone travel: show the photo's local time and zone; never convert to the phone's current zone in the summary.
- Duplicate names across folders: Where it lives shows the full path.
- Hidden or excluded folder: Where it lives adds "This folder is hidden from All."
- Trash: details open from Trash shows "In Trash. Deleted for good on 12 Oct." banner with Restore.

## 13. Open decisions

1. Offline basemap: bundle a world coastline + road layer to zoom 9 (~6–10 MB), or download regional packs on demand with the model-pack flow. Recommendation: bundle zoom 6 world (≈2 MB) and offer region packs in Settings.
2. Offline gazetteer: GeoNames cities1000 (CC BY 4.0, ~140k places, ~8 MB compressed) vs cities5000. Licence attribution goes in About.
3. Write-to-file for date and location: ship in phase 1 or keep Gallery-only overrides until the write/backup policy is decided (viewer-editor research §Persistence).
4. Whether "Remove location from shared copies" should also have a per-collection default.
