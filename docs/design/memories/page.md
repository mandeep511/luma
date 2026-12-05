# Memories: the surface

The page is a **finite reading list**, not a feed. One hero, at most eleven more cards, one index shelf, then an end. Every card carries its own reason. The photo is the only decoration.

Related: [`README.md`](README.md) · [`features.md`](features.md) · [`copy.md`](copy.md) · [`motion.md`](motion.md) · [`privacy.md`](privacy.md) · [`../motion.md`](../motion.md) · [`../adaptive-layouts.md`](../adaptive-layouts.md) · [`../empty-edge-states.md`](../empty-edge-states.md)

## 1. Entry and return

| Entry | Behaviour |
|---|---|
| Explore › Memories row | Pushes `MemoriesRoute` above Explore. Explore keeps its scroll. The row is the page door, not a second shelf. |
| All shelf cover | Opens that story directly, not the page. Back returns to All with its exact date, photo, sort and offset. See all opens the page. |
| People › person › Over the years (P1) | Pushes the person chronology directly. Back returns to the person. |
| Deep link / widget / notification | Resolves to a story, a person, or the page. A story is pushed above the page, so Back lands on the page. Never opens a raw media file. |
| Story → Back | Returns to the card that opened it, in the same scroll position. A story opened from All returns to All; one opened from a notification, widget or link returns to the page. Both fade because there is no source card. |

The page is a **child task**: no root dock, task app bar, no global Search field (Search is a root action and remains where it is).

## 2. The page (phone portrait)

```
┌────────────────────────────────────┐
│ ←   Memories                    ⋯  │  56dp task bar, serif title
├────────────────────────────────────┤
│ On this day                        │  kicker 12/16, muted
│ ┌────────────────────────────────┐ │
│ │                                │ │  hero 4:5, 8dp radius,
│ │            cover               │ │  fill crop, focal point
│ │                                │ │
│ └────────────────────────────────┘ │
│ 14 November 2021                   │  serif 26/32
│ 12 photos · Goa                    │  sans 14/20, muted
│ ━━━━━━━━━━━                        │  2dp progress, only if part seen
│                                    │
│ Last weekend                       │
│ ┌────────────────────────────────┐ │
│ │          cover 3:2             │ │
│ └────────────────────────────────┘ │
│ 6–8 November 2026                  │  serif 20/28
│ 18 photos                          │
│                                    │
│ Over the years                     │
│ ┌────────────────────────────────┐ │
│ │        portrait 1:1            │ │
│ └────────────────────────────────┘ │
│ Asha                               │
│ 2016–2025 · 34 photos              │
│                                    │
│ People                             │  serif 20/28, 32dp above
│ (Asha) (Rohan) (Meera) →           │  64dp covers, 48dp targets
│                                    │
│ 96dp bottom inset                  │
└────────────────────────────────────┘
```

### Order and cap

| Slot | Type | Max | Why here |
|---|---|---|---|
| 1 | On this day (hero) | 1 | The only story that changes with today's date |
| 2 | Weekend / month recap | 2 | Recent life, before it becomes ordinary |
| 3 | Year recap | 1 | The most recent year worth revisiting |
| 4 | Person / pet portrait | 2 | A chronology, not a feed of faces |
| 5 | Then and now | 1 | A single comparison, kept rare |
| 6 | Place / trip | 2 | Places the user returns to |
| 7 | Theme | 1 | The most confident theme only |
| 8 | Similar shots | 1 | One burst worth choosing from |
| 9 | Annual recap | 1 | December–January only |

Twelve cards maximum. There is no "See all" and no infinite list: the page ends at the People shelf. A date is one tap away in All, a person in People, a place in Search, which is where browsing belongs. The selection is persisted as an ordered list with its reasons; rotation shows the same list, and a new day is a new snapshot computed off the main thread.

**The hero is reserved.** If there is no On this day story, no other card is promoted to 4:5. A random memory is not "today".

### Hierarchy

1. Kicker (12/16, muted) — the basis.
2. Cover — the subject.
3. Title (serif 26 hero, 20 others) — the name or date.
4. Meta (14/20, muted) — count, place, years.
5. Part-seen hairline (2dp bronze, under the cover, only when 0 < seen < total).

No card surface, no elevation, no chevron, no overlay type, no gradient. Cards sit directly on canvas. The 8dp image radius is the system radius; the page does not introduce a second one.

## 3. Card anatomy and variants

| Variant | Aspect | Cover | Used by |
|---|---|---|---|
| Hero | 4:5 | Fill crop, focal point | On this day |
| Standard | 3:2 | Fill crop | Recaps, years, trips, places, themes, annual, similar |
| Portrait | 1:1 | Fill crop | Person, pet |
| Split | 3:2 | Two photos, half and half, 1dp hairline | Then and now |

- **Press:** the cover goes to 0.975 with a 6% warm wash (the tile press), 90ms in, 150ms out. The text does not move.
- **Focus:** 2dp bronze ring outside the cover, 2dp canvas gap. Visible for keyboard, switch access and TalkBack.
- **Long press / overflow:** opens the card sheet. Pointer hover and keyboard focus reveal a 40dp overflow disc at the cover's top-end (48dp target); it is not permanently drawn. TalkBack exposes a custom action "More actions".
- **Cover resolution:** cached micro preview → develop (120ms opacity). The title and meta are available before the pixels; the card never moves when the cover lands.
- **Reason:** the kicker plus the meta is the answer. The sheet repeats it under **Why this**.
- **One target:** a card is one TalkBack node with a combined description; the overflow is a custom action, not a second node in reading order.

## 4. The People shelf

The only horizontal shelf on the page, and it is an index, not more content. It is not a second People directory: it lists only people with a chronology or a near-term story, and every item opens the chronology rather than the person's photo grid.

- 64dp face covers (16dp radius, the People cover shape), 8dp gap, name 12/16 below, "9 years" as an optional second caption. 48dp target; the whole item is one node.
- Order: people with a story first, then by name. Stable for the visit: a count change does not reorder under a finger (same rule as People).
- Appears with at least two named people who have a chronology or a person story. No "See all" — the People space is the full list.
- Native horizontal scroll, no snapping, no auto-scroll, no peeking carousel that moves by itself.
- RTL: scroll direction and item order follow layout direction.

## 5. The story (full screen)

Not a second Viewer. The story is a sequence of **plates** on canvas, so chrome never needs a scrim and type never sits on a photo.

```
┌────────────────────────────────────┐
│ ←        3 of 12              ⋯    │  canvas, 56dp, no bar fill
│                                    │
│ ┌────────────────────────────────┐ │
│ │                                │ │
│ │            photo               │ │  fit inside the safe area,
│ │                                │ │  12dp side margin, 8dp radius
│ │                                │ │
│ └────────────────────────────────┘ │
│                                    │
│ On this day · 5 years ago          │  caption 12/16, muted
│ 14 November 2021                   │  serif 18/24
│ Goa · 3 photos                     │  sans 14/20, muted
│                                    │
│ [▢][▢][▢][▢][▢][▢]                  │  filmstrip 32dp, 48dp targets
└────────────────────────────────────┘
```

| Region | Behaviour |
|---|---|
| Top chrome | Back (48dp), counter "3 of 12" (sans caption), overflow (48dp). Tap the photo toggles chrome; it never auto-hides on a timer. |
| Plate | Fit, not fill: a portrait stays portrait, a landscape letterboxes. No crop in the story. 12dp canvas margin keeps it a plate. |
| Caption band | The story's reason line, then the **item's** date (or the person and year for a chronology), then the item's place and the story count. For a single-day anniversary the item date and story date coincide. Content-driven height; at font scale 2.0 the plate shrinks, nothing clips. |
| Filmstrip | 32dp thumbnails, current with a 2dp sand ring. Tap jumps. Hidden when chrome is hidden. |
| Paging | Horizontal 1:1, neighbours at ±(width + 24dp), release on `carry`. The filmstrip is the explicit next/previous path; TalkBack also exposes "Next photo" and "Previous photo" actions. Tap never pages: tap toggles chrome. |
| Play | P1. Manual only; a rendered highlight with music is deliberately not built. When offered: 4s per photo, 180ms crossfade, determinate hairline in the caption band, pause on touch, no music, no Ken Burns. |
| Video | P1. A still with a 12dp play badge; tap plays inline, bounded decoder, no autoplay and no audio until the user asks. |
| End | "That's all 12." + "Open 14 November 2021 in All" + "Done". No share, no export, no rating. |
| Related shelf | 3–5 cards under "More from 2021" or "More in Goa", 148×185, horizontal. Tapping pushes another story; Back returns to this story's end, then to the page. **One hop only:** a story opened from a related shelf shows no related shelf of its own, so a chain cannot become a feed. |

The first frame always carries the reason. A resumed story opens at the first unseen item, not the first item; the counter shows the real position. **Start over** lives in the overflow.

## 6. Person over the years (P1)

A quiet chronology, not a pager of every photo and not a transformation.

```
┌────────────────────────────────────┐
│ ←   Asha                        ⋯  │
│     Over the years                 │  subtitle 12/16 muted
├────────────────────────────────────┤
│ (96 cover)  Asha                   │  serif 26/32
│             34 photos · 2016–2025    │
│ One photo from each year Asha      │  body 14/20 muted,
│ appears in.                        │  max 34ch
│                                    │
│ 2025 ─┬─ ┌──────────────┐  6 photos │  year serif 18/24,
│       │  │   photo 3:2   │           │  3:2 thumb 240 wide
│       │  └──────────────┘           │
│ 2024 ─┼─ ┌──────────────┐  4 photos │
│       │  │   photo 3:2   │           │
│       │  └──────────────┘           │
│ 2022 ─┼─ ┌──────────────┐  9 photos │
│       │  └──────────────┘           │
│                                    │
│ Years without a clear photo are    │  footnote 12/16 muted
│ left out.                          │
└────────────────────────────────────┘
```

- **Rules.** One representative photo per year (the highest-quality confident face crop's source photo, not the crop alone); up to three shown per year on wide windows. A named person with fewer than three years does not produce a card. Unnamed clusters never appear. No cross-year merge, no lookalike fill.
- **Year rail.** End edge, 3dp visual, 48dp hit, appears while scrolling and on pointer hover; hides after 1500ms idle. Years are the only detent level: de-clicked warp, `detent` settle, one haptic per year crossed. A sand bubble shows "2019 · 4 photos" 56dp from the finger. Accessible alternative: the rail is an adjustable control; Up/Down moves a year; the overflow lists the years as a menu.
- **Actions.** Tap a photo → a viewer scoped to that person and year (P1), with Back returning to the year. The year count is a 48dp target that opens the same scope. Overflow: **Compare two years** is deliberately absent; then-and-now is a place feature, not a face feature. **Not this photo** removes the representative and picks the next; undoable.
- **Cover.** The person's 96dp cover uses the same cover as People. Changing it in People changes it here; there is no second cover.
- **Empty.** A deep-linked person with fewer than three years: "Asha appears in 2 years. A timeline starts at 3." + "See all photos of Asha".

## 7. Then and now (P1)

A comparison the user scrubs. It never plays by itself.

```
┌────────────────────────────────────┐
│ ←   Goa                         ⋯  │
│     Then and now                   │
│ ┌────────────────┬───────────────┐ │
│ │                │               │ │
│ │      2016      │     2024      │ │  one image, split at 50%,
│ │                │               │ │  2dp hairline, 40dp grabber
│ │                │               │ │
│ └────────────────┴───────────────┘ │
│                                    │
│ 2016                        2024   │  caption, start/end
│ 8 years apart · the same spot      │  body 14/20 muted
│ [ Then ] [ Now ]                   │  accessible toggle, 48dp
└────────────────────────────────────┘
```

- **Open state:** 50%, no intro animation, no auto-wipe.
- **Drag:** 1:1. The hairline is 2dp; the grabber is a 40dp surface disc with a 1dp line; the hit area is 48dp and can be grabbed anywhere near the line. On release within 4% of 50%, a `detent` settle brings it to half; otherwise it stays where released. One `SEGMENT_TICK` at 50% on the way through.
- **Accessibility:** an adjustable control with 10% steps, plus the Then / Now toggle. TalkBack: "Comparing 2016 and 2024. Showing 2016 on the left, 2024 on the right, half and half." Announcements only on release or toggle.
- **Reduced motion:** identical; direct manipulation is never altered.
- **Honesty:** "the same spot" only within 100 m; otherwise "near Goa". Both thresholds are ours and are stated in **How memories work**.
- **No person version.** Comparing two years of a face is the aging gimmick this section avoids.

## 8. Editing

The card sheet and the story overflow are the only places a memory is edited. The sheet is a 24dp bottom sheet, 640 max width.

| Row | Effect | Copy |
|---|---|---|
| Why this | Explains the basis, links to How memories work | "Because these photos were taken on 14 November 2021." |
| Change cover | Opens the member picker (4 columns, 72dp, current ring) | "Choose a cover" / "Use this photo" |
| Edit title | Text field, 60 characters, "Use the date" reset | "Name this memory" |
| Remove from this memory (story overflow only) | Removes one photo; story survives; undo | "Removed from this memory · Undo" |
| Hide this memory | Story gone; photos stay in All and may appear elsewhere; undo 10s | "Hidden from Memories · Undo" |
| Hide these photos (P1) | Adds the members to a hidden-media set; no memory uses them | "These photos won't appear in Memories · Undo" |
| Not now | Dismisses this story for 14 days; returns at most three times, then 90 days | "Not now" |
| Hide a person | Opens People's hidden list (one truth, no duplicate list) | "Hidden people" |
| Hide a date range / turn off a type | Opens Settings › Library › Memories | "Hidden dates", "Memory types" |

- **Persistence:** each edited field is flagged (`title`, `cover`, `membership`, `order`). Regeneration never overwrites a user edit. A changed or hidden member drops from the story; the edit survives in case it becomes eligible again.
- **Cover precedence:** user cover > best passing member > first by rank. Changing the cover never reorders the story. A stored cover that is later suppressed is re-resolved on read; the story never fails because of a cover.
- **Undo:** every hide, remove and cover change is optimistic with a token and an Undo snackbar (6s × accessibility timeout). Undo restores exactly, including position.
- **No delete.** There is no destructive action in this section. Trash and delete live in All, Folders and the Viewer.

## 9. Resume

| Question | Answer |
|---|---|
| Where does a story open? | First unseen item by stable position. All seen: first item. |
| What counts as seen? | A settled page for 1s, or advancing past it; also written on close. Debounced. |
| What is stored? | `(story_id, item_id, dedup_key_at_seen)`. A replaced file is not treated as seen. |
| What if the item is gone? | Resume at the nearest later item; if none, the end card. |
| What if the story shrank? | Recomputed on the gated member list at open; no stale index. |
| What does the card show? | A 2dp hairline under the cover when 0 < seen < total. No counts of unread. |
| Rotation / process death | The pager index and the story id are saveable; the story reopens on the same item. |

No unread badge, no "new" dot, no notification count. Resume is a courtesy, not a debt.

## 10. States

Exact copy is in [`copy.md`](copy.md). A state never renders placeholder cards; photos use micro preview → develop, text and metadata skeletons never appear on this page.

| State | Surface | What it says | Action | Material |
|---|---|---|---|---|
| First selection building | Page, status line under the bar | "Looking through 8,240 photos for 14 November." | — | 2dp determinate hairline |
| Partial coverage | Page, status line | "Built from the 4,200 photos Gallery can read so far." | Coverage | Line |
| Cover pending | Card | Nothing | — | Micro preview, then develop |
| Empty today | Page | "Nothing from today, yet." | Open today in All · How memories work | Ink, lower-start |
| Empty, no memories at all | Page | "No memories yet." | Open All · How memories work | Ink |
| Source unavailable | Page, status line | "1,630 photos are on the SD card." | Sources | Line |
| Error | Page | "Gallery couldn't read your memories just now." | Try again | Ink |
| Expired deep link | Page | "This memory isn't here now." | Open Memories · Open All | Ink |
| Item gone in a story | Story | "1 photo is no longer available." | — | Snackbar, no title |
| Story below minimum | Story | "This memory has changed." then closes | — | Snackbar |
| Person under three years | Person page | "Asha appears in 2 years. A timeline starts at 3." | See all photos | Ink |
| Semantic types off (P1) | Page, quiet line under the cards | "People, places and themes appear when photo understanding is on." | Turn on understanding | Line |

**Not-ready is not empty.** If coverage is partial, the page never says "no memories"; it says what it looked at. If every candidate is suppressed, the generic empty state shows; a count of hidden memories is never displayed.

## 11. Adaptive

| Window | Page | Story | Person |
|---|---|---|---|
| Compact portrait | One column, 24dp margins, hero 4:5 | Plate fit; caption below; filmstrip 56dp | One column, year rows |
| Compact landscape | Start rail; column max 560; hero height ≤ 60% of window | Photo at start, 280dp caption column at the end, filmstrip along the bottom | One column, wider year photo |
| Medium | One column, max 640, start-aligned | Plate centred, caption below; actions in a 560 pill | One column |
| Expanded / Large | Hero spans; cards in 2 columns (24 gutter); content max 1120, start-aligned at x = 88 + 24 | Plate max 840, centred on canvas; caption below | Two columns: years at start, selected year's photos at end (list-detail) |
| Tabletop | Single column | Photo upper half; caption + filmstrip lower half | Single column |
| Book (vertical hinge) | Single column | Photo on the larger half; caption on the other | Years on one half, photos on the other |
| Desktop window | Pointer hover reveals overflow; keyboard covers every action | 48dp arrows on the sides; Esc closes | Focus order preserved |

- **Explore row:** one quiet list row, never covers. Its supporting line is the reason ("On this day · 14 November 2021") or an honest "No memories yet". It stays when the shelf is off or empty so the page is reachable; a second photographic shelf is duplication.
- **All shelf:** part of the scrolling title item, so the grid geometry never changes. It shows up to six ready stories as photographic covers with a short title and reason, and a partial next cover signals horizontal browsing; See all opens the page. The shelf region claims horizontal drags so a swipe over it or its caption never changes the root page. Hidden while picking photos and when the setting is off. A cover opens its story; Back returns to All.
- **Minimum window 320 × 320:** one column, 16dp margins, covers keep their aspect; the caption band can take up to 45% of the height, and the plate takes the rest.
- **Posture changes** re-measure only. The story keeps its item; the page keeps its anchor (story id + pixel offset).

## 12. Accessibility

- **TalkBack order (page):** back → "Memories" heading → overflow → each card in order → People heading → each person → end. A card is one node: "On this day. 14 November 2021. 3 photos, Goa. Opens this memory." The custom action is "More actions".
- **TalkBack order (story):** back → "Photo 3 of 12" → overflow → the photo ("Photo, 14 November 2021, Goa") → reason → date → meta → filmstrip, with the current item selected. The counter is not a live region; it is announced on page settle.
- **No inference read aloud.** The photo description is its date, place and (for person stories) the name the user gave. No caption model, no scene guessing.
- **Targets:** 48dp for back, overflow, cards, shelf items, filmstrip thumbnails, wipe handle, year rail, segmented controls, sheet rows.
- **Contrast:** no text over photos, so every string sits on canvas or surface. Muted on canvas is 4.64:1 in the light theme; the dark theme must meet the same bar. Status colour is never the only cue; the part-seen hairline is repeated in the content description.
- **Font scale 2.0:** covers keep aspect and the page grows; titles wrap to two lines; meta to three; the story plate shrinks; the sheet scrolls. Nothing clips and no action moves below the fold.
- **RTL:** start/end semantics throughout; the shelf and filmstrip scroll in reading direction; the year rail sits on the end edge (left in RTL); the then-and-now "then" side is the reading-start side; the years follow chronological order in reading direction.
- **Reduced motion:** see [`motion.md`](motion.md). Every action remains available; fades replace travel; direct manipulation is unchanged.
- **Error and state panels:** headline is a heading, body then actions; decorative frames are skipped; one action is primary and named for its outcome.

## 13. Performance contract

- **One snapshot.** The page reads a persisted selection: story ids, reasons, cover refs, counts, seen fractions. No query per card, no recomputation on rotation, no per-frame database work.
- **Stable keys.** `story_id` for cards, `person_id` for shelf items, `media_id` for filmstrip items; `contentType` is `Hero | Card | ShelfHeader | Person | Filmstrip`. No index keys.
- **Pixels never recompose.** Cover loading is a draw-phase read of the painter state; a cover landing invalidates one item's draw, not the list. The part-seen hairline is a `State<Float>` read in draw.
- **No allocation in hot paths.** Card bindings are remembered; the click lambda is stable; no strings built per frame.
- **Story paging** changes one caption leaf and the filmstrip's selected ring (draw-phase read). The pager itself does not recompose the page.
- **Wipe** reads the split fraction in a draw lambda; dragging recomposes nothing and performs no layout. **Year rail** calls `scrollToItem` at most once per frame and only when the year index changes; decode requests are superseded.
- **Threading:** selection and grouping on Default, covers through the existing image pipeline on IO; nothing on Main except drawing.
- **Verification:** Layout Inspector recomposition counts: 0 for a cover load, 0 for a wipe drag, 1 leaf per page settle, 1 per year crossing. One Gradle invocation at a time on the shared host.

## 14. Deep links

| Route | Resolves to |
|---|---|
| `gallery://memories` | The page |
| `gallery://memories/story/{storyId}` | The story at its first unseen item |
| `gallery://memories/story/{storyId}/item/{itemId}` | That item, if eligible |
| `gallery://memories/person/{personId}` | The chronology |
| `gallery://settings/library/memories` | Settings page |

The resolver returns one of **ready / expired / suppressed / not-found**. Suppressed and expired both land on the page with the neutral "This memory isn't here now." copy; neither reveals what was hidden. A story with fewer than the minimum readable members closes with "This memory has changed."
