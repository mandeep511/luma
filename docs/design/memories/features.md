# Memories: feature catalogue

Ranked by user value per unit of data risk, not by what is easy to build. A feature moves up only when its basis is already trustworthy. Every row links to the research mechanics; this page does not restate them.

Phase key: **First slice** is the first shippable slice; **P1** completes the section; **P2** needs a model, a surface or a seasonal window.

## Ranked catalogue

| # | Feature | What the user gets | Data dependency | Phase |
|---|---|---|---|---|
| 1 | **On this day** | The same date in an earlier year, with the photos from it | Capture-local day (`day_taken`, `date_source`), eligibility, one story per day | First slice |
| 2 | **Person over the years** | One quiet chronology of a named person across years | Face clusters, user names and corrections, per-year confidence | P1 |
| 3 | **Weekend, month and year recaps** | The weekend just had, a month closing, a year in one place | Day buckets, self-validating windows, ≥3 members | P1 |
| 4 | **Places and trips** | A place you return to; the shape of a few days away | EXIF coordinates, offline gazetteer (`place_name`), time gap and coarse distance | P1 |
| 5 | **Then and now** | Two years of one place, compared by hand | Resolved place name, two eligible years, optional coordinates | P1 |
| 6 | **Annual recap** | A year made finite: counts you can check | Dated media, coverage, named people and places | P2 |
| 7 | **Themed memories** | A recurring pleasure you never labelled | Image labels or embeddings, a memories-only safety verdict, closed vocabulary | P2 |
| 8 | **Similar shots / best shot** | Four frames of one moment; choose the one that holds it | Burst relation, bounded decode, semantic edges kept separate | P2 |
| 9 | **Pets** | The same animal, different years | Pet detector and pet clusters; a user-given name | P2 |
| 10 | **Two-person moments** | The two of you, across years | "This is me", one named person, both eligible | P2 |
| 11 | **Home-screen widget** | One memory on the home screen, not a slot machine | A selected story, daily refresh | P2 |
| 12 | **Notifications** | One quiet reminder, then silence | Opt-in, quiet hours, one candidate, re-check at tap | P2 |

---

## 1. On this day

**Beat.** The small jolt of a date repeating: the same day, another year, a room you had forgotten.

**Card.** Hero. Kicker "On this day", title "14 November 2021", meta "3 photos · Goa". One card per calendar day, deterministic tie-break; no "nearby date" filler.

**Depends on.** Capture-local day stored at ingest, never recomputed from the current zone. A photo with no capture date never appears. Feb 29 matches Feb 29 only; a nearby 28 February/1 March day is shown only as a labelled nearby state, never as an anniversary. Mechanics: [`on-this-day.md`](../../research/memories/features/on-this-day.md).

**Empty.** "Nothing from today, yet." Body: "Photos from earlier years appear here on their date. Today's photos will be here next year."

**Privacy.** Hidden date ranges and hidden people are applied before the candidate exists. A title never names a blocked person. If the only member is suppressed, the card silently does not exist; the page never says "1 hidden memory".

---

## 2. Person over the years

**Beat.** A quiet chronology, not a transformation. The same face in different rooms of a life.

**Card.** Face-crop cover, kicker "Over the years", title "Asha", meta "2016–2025 · 34 photos". Opens the year timeline, not a pager of every photo.

**Depends on.** A **user-named** face group; unnamed clusters never get stories. Corrections are authoritative. One representative photo per year, plus up to two more from that year on wide windows; a year with no confident face is left out, never filled with a lookalike. No automatic cross-year merge. Mechanics: [`people-over-years.md`](../../research/memories/features/people-over-years.md).

**Empty.** On the person page: "Asha appears in 2 years. A timeline starts at 3." Action: "See all photos of Asha". A person with fewer than three years never produces a card.

**Privacy.** Person stories require a name the user gave. Hiding a person removes the subject, the cover and the name from every derived output, including counts and stats. No aging slider, no "watch them grow", no face morph. Hiding reuses People's one hidden list; Memories does not own a second one.

---

## 3. Weekend, month and year recaps

**Beat.** The weekend you just had, before it becomes ordinary; a month closing with more in it than you thought; a year made finite before the annual recap counts it.

**Card.** 3:2. Kicker "Last weekend" only when the window truly is the last one; otherwise "September 2025". Title "6–8 November 2026", meta "18 photos". Month: "October 2025", "42 photos · 6 places". Year: kicker "The year", title "2023", meta "212 photos · 9 places". Year cards are ordinary recaps; the annual recap later adds checked counts, not new membership.

**Depends on.** Day buckets and windows that validate themselves: Friday–Sunday, 1st–last, 1 January–31 December, ≥3 members. The weekend is the most recent complete one; we do not claim it was the most active. Mechanics: [`recaps.md`](../../research/memories/features/recaps.md).

**Empty.** "No weekend photos this time." / "October has no photos yet." / "2023 has no photos yet." Only shown when that window exists but is thin, not when the whole section is off.

**Privacy.** One suppressed member removes the member, not the card; below three remaining members the card drops. A hidden place removes the place name from the meta.

---

## 4. Places and trips

**Beat.** A place you keep returning to, and the shape of a few days inside it.

**Card.** Trip: "Trip", "Goa, 12–19 December 2023", "86 photos". Place: "Place", "Goa", "2021–2025 · 212 photos".

**Depends on.** Capture metadata plus the offline gazetteer. A trip needs a time gap and a coarse distance from the user's other photos; when either is missing, the card falls back to "Place" and says only what is known. No map, no location history. Mechanics: [`trips-and-places.md`](../../research/memories/features/trips-and-places.md).

**Empty.** "Places need a location in the photo." / "No trips yet." Never a fabricated place from a folder name.

**Privacy.** Never label a place home, work, or a life event. Never read coordinates back as a place; always the resolved name. A map is out of scope in this folder: a map reveals where a person has been, and a list does not. A hidden place or hidden date range drops the whole card.

---

## 5. Then and now

**Beat.** The place stayed; you changed. Or the place changed; you stayed. The user does the comparing, not the app.

**Card.** A static split cover at 50%, kicker "Then and now", title "Goa", meta "2016 and 2024 · 8 years apart". The full screen is a hand-scrubbed wipe, never an auto-playing trick.

**Depends on.** A resolved place name and two eligible years at that place. Within 100 m, copy may say "the same spot"; otherwise "near Goa". Both thresholds are ours (P) and must be labelled. Research boundary: [`trips-and-places.md`](../../research/memories/features/trips-and-places.md).

**Empty.** Nothing on the page. Then and now is a card type, not a section: a place with only one year simply produces no card. **How memories work** states the two-year rule, so the absence is explainable without a placeholder.

**Privacy.** If either year or the place is hidden, the whole card drops; never show half a comparison. No person-morph version. The wipe is direct manipulation and works identically under reduced motion.

---

## 6. Annual recap

**Beat.** A year made finite. A sense of scale without a personality test.

**Card.** In season only (15 December–31 January). "The year", "2025, in review", "1,842 photos · 37 places · 9 people". Opens a short sequence of months and a coverage line.

**Depends on.** Dated media and deterministic counts. Coverage is stated: "Based on 1,842 photos dated 2025." No persona, colour, smile or streak statistics. Three quality tiers are not copied; there is one honest rendering. Mechanics: [`annual-recap.md`](../../research/memories/features/annual-recap.md).

**Empty.** Before December: "2025 isn't over yet." If dates are thin: "Not enough of 2025 has dates yet." Never a partial year presented as complete.

**Privacy.** Every stat applies the same gate: a hidden person cannot be "top face", a hidden place cannot appear, a hidden month is not counted. Only user-named people are counted. No upload, no narration, no music.

---

## 7. Themed memories

**Beat.** A recurring pleasure you never labelled: the water, the hills, the evenings.

**Card.** "Theme", "By the water", "24 photos, 2019–2025". At low confidence the title is neutral: "Photos from 2019–2025". Kicker stays "Theme" so the basis is never hidden.

**Depends on.** Image labels or embeddings from the existing search index, plus a memories-only safety verdict distinct from search safety. A closed vocabulary of six themes, an explicit confidence floor, and ≥3 credible photos. A failed label is not a positive label. Mechanics: [`themed-memories.md`](../../research/memories/features/themed-memories.md).

**Empty.** "Themes appear after photo understanding." with "See coverage" when indexing is partial. No theme card is invented from a green image.

**Privacy.** Drop an item that fails the memories-only safety verdict; drop the card if too few remain. No place name when the place is hidden. No "celebration", "wedding", "party", "hospital" or other life-event vocabulary. Themes are never merged across years to make a nicer story.

---

## 8. Similar shots and best shot

**Beat.** Four frames of one laugh; choosing the one that holds it.

**Card.** "Similar shots", "Four frames, one evening", "24 August 2023". The card is a contact sheet of the burst; it opens a comparison. Choosing a frame sets a cover or a favourite; it never deletes.

**Depends on.** A burst relation separate from exact duplicates and semantic neighbours; never transitively merged. Bounded decode; best-shot compares only within one burst. Mechanics: [`similar-shots.md`](../../research/memories/features/similar-shots.md).

**Empty.** "No bursts to compare." A single frame is not a "similar shots" story.

**Privacy.** A score is never presented as objective quality. The user's choice wins. A suppressed frame cannot remain a stored cover; the cover is re-resolved on read. No automatic delete.

---

## 9. Pets

**Beat.** The same animal, different years, with the same expression.

**Card.** "Over the years", "{pet's name}", "2019–2025 · 28 photos". Same chronology shape as a person, different detector.

**Depends on.** A separate pet detector and pet clusters. Human-face thresholds are not reused. A pet story needs a user-given name; an unnamed pet produces no card and no "Pet 3" placeholder. Mechanics: [`people-over-years.md`](../../research/memories/features/people-over-years.md) (pets section).

**Empty.** "Pets need a pet model and a name." Until the model is qualified, the type is not offered at all rather than shown empty.

**Privacy.** A pet cluster is not a person and is never merged into one. Hidden pets hide their subject. No "last photo" inference. No pet story from a photo whose person is blocked if the person is the only reason the photo is grouped.

---

## 10. Two-person moments

**Beat.** The two of you, across years, without the app naming the relationship.

**Card.** "Two of you", "You and Asha", "2019–2025 · 18 photos". Requires "This is me" and one named person. The alternative source is a user-created shared collection, never an inferred one.

**Depends on.** People's "This is me" marker, one named person, both eligible in the same photo. No contacts, chats, calendars or other apps. Research boundary: Snapchat's friendship flashbacks are server and chat-derived; [`02-snapchat.md`](../../research/memories/02-snapchat.md).

**Empty.** "Set This is me and name one person to see this." Nothing else is shown.

**Privacy.** No relationship words ("partner", "mum", "best friend"). If either person is hidden, no card. No count of photos with a person on the lock screen or widget. No "shared with" surface; sharing stays in the Viewer.

---

## 11. Home-screen widget

**Beat.** A memory on the home screen, not a slot machine.

**Card.** One story, one cover, one date. No rotation during the day. Tap opens the story; empty state is the date only.

**Depends on.** The selected story and a daily refresh at a user-chosen time (default 08:00), or on first open. No background scanning just for the widget.

**Empty.** "No memory today." Tapping still opens Memories.

**Privacy.** Photo on the home screen by default; a widget setting offers "Show date only". The widget never declares the keyguard category, so it does not appear on the lock screen. No person names in the widget label. No counts.

---

## 12. Notifications

**Beat.** A nudge that arrives once, then leaves.

**Card.** Not a card. Channel `memories`, low importance, no sound, no vibration, no badge, private lock screen.

**Depends on.** Opt-in, one eligible story, quiet hours (never 20:00–09:00), at most one a week and one a day, On this day and the annual recap only. Person and place stories are not notified by default. Re-resolve at post and at tap; expire after 24 hours.

**Empty.** No notification. Silence is the correct empty state.

**Privacy.** Public version is "A memory from 2019" / "Tap to look." No cover, no name, no place, no count. `VISIBILITY_PRIVATE`, no big picture, no public thumbnail. This **amends** [`notifications.md`](../notifications.md) §5.8 ("Memories… never posted"); until accepted, ship with no memory notifications.

---

## Deliberately absent

| Not built | Why |
|---|---|
| Birthdays, festivals, "years since" | Assumes culture, family or loss. The dates are in the photos; the app should not editorialise them. |
| Face aging, "watch them grow" | A gimmick that turns a person into a before/after. The chronology is the feature. |
| "Last photo of…" | Requires an inference about death or absence that no gallery should make. |
| A map of memories | Reveals where a person has been. A place list answers the same question with less exposure. |
| Highlight video with music | A soundtrack asserts a mood and drags licensing, render cost and export into the first slice. Stories are still sequences. |
| LLM narration of a year | The counts are checkable; a narrator is not. |
| Shared albums, follows, comments | There is no social graph, and inventing one changes what the product is. |
| An infinite "all memories" archive | A finite page is the product. The library is the archive. |
