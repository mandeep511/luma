# Memories

Status: production scope, 14 November 2026. The metadata surface (page, story, person chronology, editing, settings, quiet reminder, widget) is implemented in `:feature:memories` and wired from `:app`; provider-dependent types remain behind their engine work. This folder extends [`docs/spec.md`](../../spec.md); the spec wins every conflict. Research base: [`docs/research/memories/`](../../research/memories/README.md). Voice and states: [`empty-edge-states.md`](../empty-edge-states.md). Motion: [`motion.md`](../motion.md). Layout: [`adaptive-layouts.md`](../adaptive-layouts.md).

## Why this exists

A gallery answers "where is that photo?". A library of 23,000 photos is also a record of a life, and the dates are already in it. Memories does one job: put a small number of dated things in front of you, say why each one is there, and get out of the way.

It is not a second library. It is a **reading list made from the library you already have**.

## What it is not

| Not this | Because |
|---|---|
| A social feed | No follows, likes, comments, view counts, or anyone else's photos. There is no other person on the other side. |
| Engagement bait | No streaks, badges, "N memories waiting", "you'll love this", re-engagement pushes, or infinite scroll. |
| An AI life narrator | No persona, no "your vibe", no inferred life events, no face aging, no "last photo of…". |
| A second viewer | A story opens the same photos. All remains the place to browse a date. |
| A backup or share surface | Nothing leaves the phone. Export and sharing stay in the Viewer. |
| A dashboard | At most 12 cards, then the page ends. Sections are not modules and there are no counts of hidden things. |
| A holiday calendar | No assumed birthdays, festivals, anniversaries or cultural occasions. |

## Where it lives

| Surface | Entry | What it shows |
|---|---|---|
| All | A bounded photographic shelf in the scrolling header, switchable off | Up to six ready stories with real covers, a short title and the reason; a cover opens its story, See all opens the page |
| Explore | One quiet page row, no covers | The honest state line ("On this day · 14 November 2021" or "No memories yet"); opens the page and keeps settings reachable |
| Story | Child task screen | The photos, one at a time |
| People (P1) | "Over the years" on a person page | That person's chronology |
| Search, Folders, Viewer | No change | Memories never interrupt finding or viewing |
| Widget, notification (P2) | Opt-in delivery surfaces | One story; no feed, no rotation |
| Settings | Library › Memories | What appears, hidden dates and photos, history |

**Why not a fourth root tab.** The root is for finding. A fourth destination makes the app about the past and breaks the All / Folders / Explore contract in the spec.

**Why the shelf lives in All's header.** It scrolls away with the title item, so the grid geometry never changes; it gives the photos their voice without becoming a fourth destination or a feed. Explore deliberately does not repeat it: one discovery surface, one page-level door.

**Why Explore still has a row.** The page, its settings and its history must remain reachable when the owner turns the shelf off or has no ready story. A row is the honest minimum; a second shelf would be duplication.

## Principles

1. **The photo is the subject.** One hero per page. No card surface, no type over photos, no gradients, no glass, no confetti.
2. **Every card says why.** Date, place, person, year, or theme. If the basis cannot be stated honestly, the card does not exist.
3. **Finite by design.** Twelve cards at most, then an end. No archive to scroll, no "more" that never stops. A date is one tap away in All, a person in People, a place in Search.
4. **The user is the editor.** Cover, title, membership, hide. Regeneration never overwrites an edit.
5. **Privacy is a gate, not a setting.** One function applies suppression to candidates, covers, titles, counts, stories, exports and delivery. A second implementation will drift.
6. **Quiet by default.** No sound, no badge, no notification until asked. Nothing loops. Nothing animates to fill time.
7. **The past is not content.** No scores, no ranking the user can see, no "engagement". The measure of success is that someone closes the app and looks up.

### Visual language

Pearl light and Umber night, unchanged: canvas, surface, ink, muted, bronze, sand, line; editorial serif for titles and dates; sans for controls and meta; photos carry the colour. No new tokens, no second radius, no gradient, no glass, no shadow on a card. The only status cue on a card is the 2dp part-seen hairline, and it is always repeated in the content description.

## The shape of a memory

A story is a **scope** (a day, Friday–Sunday, a month, a calendar year, a place, a person), an ordered member list, a cover, a title and a reason. The window validates itself: a weekend starts on Friday, a month starts on the 1st, an anniversary is one day. Membership is ordered rows, not an encoded blob. The cover is its own column. Read state is keyed by story identity, never by "years ago". The proposed record set is in [`implementation/data-model.md`](../../research/memories/implementation/data-model.md); this design does not invent a different one.

## What "why am I seeing this" means

Every card has a **kicker** (the basis) and a **meta line** (facts). The card sheet carries **Why this**, the same sentence, and a link to **How memories work**. No inference is ever phrased as fact.

| Kicker | Title | Meta |
|---|---|---|
| On this day | 14 November 2021 | 3 photos · Goa |
| Over the years | Asha | 2016–2025 · 34 photos |
| Trip | Goa, 12–19 December 2023 | 86 photos |
| Theme | By the water | 24 photos, 2019–2025 |

For the theme row, "Why this" reads "Grouped by what is in the photos", not "You love the sea". For the trip row, it reads "Photos taken in and around Goa between 12 and 19 December 2023", not "Your holiday".

## Docs in this folder

| File | What it settles |
|---|---|
| [`features.md`](features.md) | Ranked catalogue, phases, emotional beat, empty state, privacy rule per feature |
| [`page.md`](page.md) | The surface, card anatomy, story, person chronology, then-and-now, editing, states, adaptive and accessibility |
| [`motion.md`](motion.md) | Only the transitions that carry meaning, on existing tokens |
| [`copy.md`](copy.md) | Every string, and the words we do not use |
| [`privacy.md`](privacy.md) | Hiding, cooldowns, lock screen, vault, what is never resurfaced |
| [`scope.md`](scope.md) | The production scope, acceptance criteria, build order |

## Limits of this design

- The research recovered **mechanics, not ranking**. No formula, cooldown, threshold or taxonomy is claimed as parity with Google Photos or Snapchat.
- Every number in this folder is a proposal to tune against real libraries and people, not a measurement.
- Person stories depend on the face model and on user corrections. Until those are trustworthy, the section is honest with date memories only.
- Notifications are the one place this design amends an existing doc: [`notifications.md`](../notifications.md) §5.8 says memories are never posted. [`privacy.md`](privacy.md) proposes an opt-in, off-by-default exception. Until that is accepted, ship without memory notifications; the section is complete without them.
