<<<<<<<< HEAD:docs/design/memories/first-slice.md
# Memories: first slice

The first slice that is genuinely useful and cannot lie: **On this day**, from photo dates alone, on a page that knows when to be empty.

No ML, no network, no notification, no widget, no video, no music. The engine already produces on-this-day, recaps, person chronologies, trips/places, similar shots, annual recaps and themes from local metadata; this page defines the first surface, not the limit of the repository.
========
# Memories: build scope

The section is complete when it can honestly say what it knows, keep quiet when it knows nothing, and never invent a life event. This page is the **scope and build order** for the production section: what ships now, what waits for a provider or a qualified model, and what is deliberately absent.

No model is required for the metadata path. Providers and models extend the section; they never gate its first useful surface.
>>>>>>>> memories-ui:docs/design/memories/scope.md

## 1. The cut

The engine repository already produces recaps, person chronologies, trips/places, similar shots, annual recaps and themes. The table below describes the first **surface**, not the limit of the repository; later screens consume the same persisted story rows.

| In | Out |
|---|---|
| Memories page in Explore, with the task app bar | A fourth root destination |
| One All header line, when a today story exists, switchable off | Any shelf, card or feed on All |
| On this day: one story per calendar day, capture-local | Recaps, years, people, places, themes, annual, similar, pets, two-person |
| Hero card reserved for today; standard, portrait and split variants | The split comparison until a place provider exists |
| Story: plate, pager, caption, filmstrip, end card | Play, video, related shelf |
| Resume: first unseen item, part-seen hairline | Unread counts, badges |
| Cover, title, remove photo, hide story, not now, Why this | Chapters, reorder, multi-select |
| Hidden dates, hidden people, type off, Clear what you've seen | Hidden photos set until the hidden-media set exists |
| On this day, week and month recaps, person over years, trips, similar shots | Themes and annual recap until their provider lands; then the same card/story contract |
| Opt-in quiet reminder, off by default; home-screen widget | Lock-screen photo, badges, sound, generated video, LLM narration |
| Empty, partial, error, unavailable, expired, consent/model states | ML readiness beyond the metadata path |
| Both themes, font 2.0, TalkBack, RTL, reduced motion | - |

<<<<<<<< HEAD:docs/design/memories/first-slice.md
Starting with one story type is not a limitation to apologise for. It is the one that works with every dated library and needs no model, no permission beyond photo access, and no inference. The rest of the engine can be surfaced later without changing the persisted story record.
========
The metadata path works on every dated library with no model, no permission beyond photo access and no inference. Providers add types; the page, story, policy and settings do not change shape when they do.
>>>>>>>> memories-ui:docs/design/memories/scope.md

## 2. Acceptance criteria

Each line is a test, not an intention.

| # | Criterion |
|---|---|
| 1 | With three eligible photos dated 14 November 2021 and none on other days, Memories shows one card: "On this day", "14 November 2021", "3 photos"; the place appears only when a resolved name exists. |
| 2 | The card opens all three photos in the same order, with the reason line, and Back returns to the same card and scroll position. |
| 3 | At most one story exists per calendar day; a second candidate does not duplicate the card. The tie-break is deterministic and documented. |
| 4 | An EXIF-preserved import with a new file modified time appears on its capture date. A device time-zone change does not move it. |
| 5 | 29 February matches 29 February only. There is no 28 February substitution, and the policy has a test. |
| 6 | A photo with no capture date, a trashed photo, an excluded source, a locked source and a non-granted photo never appear in a candidate, cover, title, count, story or deep link. |
| 7 | A hidden date range removes its photos; two overlapping ranges compose; removing one does not un-hide a photo still covered by the other. The card drops when no member remains, with no placeholder and no hidden count. |
| 8 | Hiding a story is undoable for 10 seconds, never deletes a photo, and survives restart. Removing one photo keeps the story and is undoable. |
| 9 | A changed cover or title survives restart and a regeneration; regeneration never overwrites a user-edited field. |
| 10 | A story resumes at the first unseen item by stable position. Process death and rotation reopen on the same item. A replaced file (new revision) is unseen again; an edited recipe is not. |
| 11 | Seen state is computed after the privacy gate: a story whose only unseen item is hidden does not read as new. |
| 12 | Empty today, no memories at all, partial coverage, source unavailable and read error are five visually and verbally distinct states; none renders a placeholder card. |
| 13 | With photo access revoked, the section shows the access state and draws no cached covers. |
| 14 | TalkBack order is back → title → overflow → cards → end; each card is one node with the reason, title, meta and "Opens this memory"; the overflow is a custom action. Every target is 48dp. |
| 15 | Font scale 2.0, RTL and both themes render without clipped text, overlapping chrome, or an action below the fold. The story plate shrinks as the caption grows; nothing clips. |
| 16 | Reduced motion removes travel and settle, keeps 120ms fades, and never alters direct paging. |
| 17 | A cover landing recomposes no card; a card list scroll composes each item at most twice; no query runs on Main; the page reads one persisted snapshot. |
| 18 | The section works in airplane mode and makes no network request. No notification permission is requested until the user opts in; before that no channel exists and nothing is posted. |
| 19 | Deep links resolve to ready / expired / suppressed / not found. Suppressed and expired land on the neutral page copy; neither reveals what was hidden. |
| 20 | The All header line appears only when a story exists, can be turned off, and is absent in the photo-picker task. |

## 3. Build order for the UI agent

Do these in order. Each step ends with something reviewable and testable; later steps must not be needed for an earlier one to be useful.

| Step | Build | Done when |
|---|---|---|
| 0 | Read the contract: spec, quality standard, [`page.md`](page.md), [`copy.md`](copy.md), [`privacy.md`](privacy.md), [`motion.md`](motion.md), `../motion.md` §4/§8a/§8c, `../empty-edge-states.md`, [`implementation/data-model.md`](../../research/memories/implementation/data-model.md). | The gate, the window invariants and the "why" line are understood before any UI. |
| 1 | **Policy and selection** in `:core:data` (new repository): eligibility, hidden-date ranges, type preference, one story per day, deterministic tie-break, reasons. Pure function of (snapshot, policy, now). | Unit tests for every criterion in §2 rows 3–7, 11. No UI yet. |
| 2 | **Story records** in `:core:database`: story + ordered items + read state. Persist the selection the UI showed; do not recompute per frame. Keyset or one snapshot is fine at this volume; no full-library materialisation. | Persist, reopen, and a process-death fixture. |
| 3 | **Page shell** in `:feature:memories`: route, task bar, hero card, card list, end; Explore space entry; All header line. No story yet. | Empty, one-card and many-card states; the Explore card and All line behave as specified. |
| 4 | **Story**: plate, pager, caption, filmstrip, end card, deep-link fade, back flight from the card. | Open/close continuity, paging, reduced motion, and a story opened with no source card. |
| 5 | **Actions**: card sheet, Why this, cover picker, title editor, remove, hide, not now, undo. | Every edit persists, undoes exactly, and survives restart. |
| 6 | **Settings**: Library › Memories, type switch, hidden dates, Clear what you've seen, How memories work. | A hidden range changes the page on return; the type switch empties it honestly. |
| 7 | **States and access**: first build, partial, empty today, empty all, source unavailable, error, revoked, expired link. | All five states in §2 row 12, plus revocation, look distinct and have one working action. |
| 8 | **Accessibility and polish**: TalkBack, 48dp, 2.0, RTL, both themes, focus/hover, reduced motion, screenshot goldens. | The §2 rows 14-16 pass on the benchmark build and in goldens. |
| 9 | **Host wiring**: Explore, All line, deep links, Back, process restoration. | The whole route works from a cold launch, from Explore, from All and from a link. |
| 10 | **Person chronology**: year rows, representative photo per year, one-hop story at a year, People hand-off. | A person card opens a timeline, not a pager of every photo. |
| 11 | **Quiet reminder**: opt-in off, channel created on opt-in, permission in context, quiet hours, weekly cap, private lock screen, tap re-resolution. | No channel and no permission request before opt-in; tap after suppression lands on neutral copy. |
| 12 | **Widget**: home-screen only, cover + date or honest empty, tap to Memories. | The widget draws no sample media and never names a person. |
| 13 | **Provider hand-off**: trips/places, similar shots, themes, annual recap, stats. | A provider that lands later uses the same card/story/policy path; no placeholder control before it does. |
| 14 | **Device walk** on a physical Pixel 9, release/benchmark build. | The report states device, build, workload and what remains unverified. |

Parallel builders, if used: (a) policy + database, (b) feature UI, (c) host wiring and deep links, (d) independent accessibility/golden review. Freeze the repository interface after step 1. One Gradle invocation at a time on the shared host.

## 4. What to stub, and what not to fake

- **No fake controls for an unready provider.** Themes and the annual recap appear only after their provider returns a credible card; until then their type switches are absent, not greyed. A trip without a resolved place keeps a neutral date title.
- **No fake counts.** Do not invent "12 memories". The only numbers are real counts from the snapshot.
- **No demo media.** Empty states do not use sample photos.
<<<<<<<< HEAD:docs/design/memories/first-slice.md
- **No notification channel** in the first slice. Do not create one "for later"; a channel created and never used appears in system settings as a promise.
- **No widget**. Do not register a provider that only shows a placeholder.
- **No video.** Video files are excluded from the first slice candidates; the story is photos only. State it in How memories work.
========
- **No channel before opt-in.** The `memories` channel is created when the user turns the quiet reminder on, never at first launch. A channel created and never used appears in system settings as a promise.
- **No placeholder widget.** The provider draws a real date or the honest "No memory today."; it never draws a sample photo.
- **No video.** Video files are excluded from candidates; the story is photos only. State it in How memories work.
- **Experiment-gated work is honestly unavailable**, not a disabled fake: rendered highlight with music, LLM narration, pet recognition, map/place database, cross-year face merge and social memories.
>>>>>>>> memories-ui:docs/design/memories/scope.md

## 5. Fixtures and tests

| Fixture | Proves |
|---|---|
| Three photos on 14 Nov 2021; one on 14 Nov 2019 | One card, correct count, order |
| A photo on 29 Feb 2020 and 29 Feb 2024 | Leap-day matching |
| A photo with EXIF 14 Nov 2021 and mtime 2026 | Capture-local day |
| The same library after a +14h zone change | No movement |
| A photo with no capture date | Excluded |
| A trashed photo, an excluded source, a locked source, a revoked grant | Never a candidate; access state |
| Two hidden ranges over one photo | Composition; remove one, still hidden |
| A day with one photo | Single-plate story, no filmstrip |
| A day with zero photos | Empty today, not "no memories" |
| A 23k library with 400 candidate days | Selection bounds, cold open, scroll |
| A story half seen, then one member hidden | Resume recomputed after the gate |
| Process death mid-story | Same item, same page |
| A cover that is suppressed after being chosen | Cover re-resolves, story survives |

Test tiers: unit (policy, windows, resume, selection), Robolectric (states, TalkBack semantics, goldens for light/dark/2.0/RTL), one recomposition guard (cover landing, list scroll), one device walk. No performance number is claimed from a debug build or a host run.

## 6. Risks and decisions to settle before code

| Risk | Decision needed |
|---|---|
| `day_taken` semantics | Confirm it is the ingest-zone capture day, immutable; never recompute from the current zone. If it is not, fix the date resolver first. |
| Feb 29 | Exact-day only, no substitution. Document in How memories work. |
<<<<<<<< HEAD:docs/design/memories/first-slice.md
| Tie-break | One story per day; the first slice has one type, so the tie-break is only between duplicate candidates of the same type. Use the highest-ranked eligible member set, then the earliest capture instant, documented. |
| Minimum members | On this day allows 1. Every other type later requires 3, except Then and now, which needs exactly the two years it compares. |
| Single-photo story | Allowed. The filmstrip is absent; the plate and caption carry it. |
| Cover mode | Fill with a stored focal point only. No crop studio in the first slice. |
========
| Tie-break | One story per day; use the highest-ranked eligible member set, then the earliest capture instant, documented. |
| Minimum members | On this day allows 1. Every other type later requires 3, except Then and now, which needs exactly the two years it compares. |
| Single-photo story | Allowed. The filmstrip is absent; the plate and caption carry it. |
| Cover mode | Fill with a stored focal point only. No crop studio in this build. |
>>>>>>>> memories-ui:docs/design/memories/scope.md
| All header line | It must not push the first photo below the fold more than the existing header already does. If a device walk shows it does, drop the line, not the grid. |
| Explore empty card | The Memories space is pinned by default. If the library has no memories, the card says so honestly rather than disappearing; revisit after the Explore empty-space audit. |
| Story open from a 4:5 card to a fit plate | The crop expands; verify it does not feel like a jump. If it does, open from a 3:2 cover on the card instead. |
| "Remove this photo" | It must read as an edit, not a delete. Copy and Undo are the whole defence; no trash glyph. |
| Deep-link suppression | The neutral copy must not say "hidden"; test the four resolver states. |

<<<<<<<< HEAD:docs/design/memories/first-slice.md
## 7. What this first slice does not claim
========
## 7. What this section does not claim
>>>>>>>> memories-ui:docs/design/memories/scope.md

- No parity with Google Photos or Snapchat, in features or quality.
- No ranking formula, cooldown or threshold from either app; the numbers here are ours.
- No face grouping, place grouping, theme or semantic understanding in this slice. A place name may appear in a date card's meta only when the catalog already has one.
- No measured performance, memory or energy result. The existing budgets in the spec apply; evidence comes from the benchmark build on a physical device.
- No claim that a date story is complete if photo access is partial. The coverage line says what was read.
