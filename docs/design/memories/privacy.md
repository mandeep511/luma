# Memories: privacy

A memory is an inference about the user's life, made on their phone. The rules here are stricter than for browsing, because a resurfaced photo is a claim about the past that the user did not ask for in that moment.

Research base: [`privacy-and-suppression.md`](../../research/memories/features/privacy-and-suppression.md) · [`resurfacing.md`](../../research/memories/features/resurfacing.md) · [`notifications-and-widgets.md`](../../research/memories/features/notifications-and-widgets.md). Data shape: [`implementation/data-model.md`](../../research/memories/implementation/data-model.md).

## 1. One gate

There is **one** visibility function, and every path calls it. A second implementation will drift.

| Path | Must apply |
|---|---|
| Candidate query | Date ranges, hidden photos, type switches, person blocks, source state, trash, undated exclusion |
| Membership | Same gate; recompute after any policy change |
| Cover | Re-resolve; a stored cover can be suppressed later |
| Title | Drop a blocked person's name; regenerate a neutral title if the name was the title |
| Counts and stats | Compute after the gate; a hidden person is not "top face" |
| Seen count / resume | Compute after the gate; a story whose only unseen item is hidden is not "1 new" |
| Story render | Re-check every item at open; skip a vanished item |
| Notification | Re-check at post **and** at tap |
| Widget | Re-check at refresh; no stale cover |
| Deep link | Resolve to ready / expired / suppressed / not found |
| Export or share | Outside this section, but the same gate; never export a member that became hidden |

Two levels, both reversible:

- **Block** — never appears in this section. Used for hidden dates, hidden photos, hidden people and a disabled type.
- **Show less** — lower priority, still allowed. Used for "Not now" and per-person/place caps. It is a selection flag, not a second hide.

## 2. Controls

| Control | Scope | Where | Effect | Undo |
|---|---|---|---|---|
| Hide this memory | One story | Card sheet | Story gone; photos stay in All and may appear in other stories | 10s |
| Hide these photos | The members | Card sheet (P1) | These media never appear in any memory | 10s |
| Not now | One story, for a while | Card sheet | 14 days; after the third dismissal, 90 days | snackbar |
| Hide a person | A named person | People's hidden list (one truth) | Removed from Memories' subjects, names, covers and stats. The person and their photos stay in People and All. | People's existing Undo |
| Hide a date range | An inclusive day range | Settings › Library › Memories › Hidden dates | Photos in the range never become members | snackbar |
| Turn off a type | On this day, Weekends, Months, Years, People, Places, Themes, Then and now, Annual | Settings › Library › Memories | Candidates of that type are not made; records are kept | immediate |
| Clear what you've seen | Read state and impressions | Settings › Library › Memories › History | Stories open from the start again; photos are unchanged | none (confirmed action) |

- **Hidden people are People's hidden people.** There is no second list. Hiding someone in People also removes them from memories; this is stated in People's hidden screen and in How memories work. A future "show less of this person" is a Memories priority flag, not a second block.
- **Hidden dates do not hide photos from All.** "Photos in these ranges stay in All." is part of the screen, not a footnote.
- **No per-story "show hidden".** Google Photos' private-memory override re-admits date- and type-hidden content. We do not copy it: it is easy to misuse and hard to explain.
- **Counts of hidden things are never shown.** The hidden list shows rules, not "3 memories are hidden". A count leaks existence.

### Date ranges compose

Use a relation (`media_id`, `range_id`), or if a materialised counter is required for query cost, keep the recovered discipline: `+1` on bind, absolute set on rebind, `-1` guarded by `> 0` on unbind, with a content-URI notify. Removing one of two overlapping ranges must not un-hide a photo still covered by the other. This is the single most testable privacy rule in the section.

## 3. Cooldowns and caps

All numbers are ours (P), chosen to keep the section quiet; none is recovered from another app.

| Rule | Value | Why |
|---|---|---|
| Impression cooldown, same story | 3 days (7 for a person story) | A story should not greet you twice in a week |
| Dismissal, same story | 14 days, then 90 days after the third | "Not now" must mean something |
| Person story cap | 1 per 7 days | A person is not a content series |
| Place story cap | 1 per 7 days | Same |
| Same media across cards | at most 2 cards per 14 days | A photo can belong to an anniversary and a person; it should not be everywhere |
| Recent vs old | at least one card older than 1 year in the first 3 | The section is not a "this week" feed |
| Recent cards | at most 1 recap before an older card | The past comes first |
| Annual recap | once per season (15 Dec–31 Jan) | A year is not a weekly event |
| Notifications | at most 1 per week, 1 per day, never 20:00–09:00 | Quiet by default |
| Screenshots and screen recordings | excluded | Utility, not nostalgia; often sensitive |
| Documents, receipts, whiteboards | always excluded | Not memories, and text is sensitive |
| Undated media | always excluded from date stories | No fabricated precision |

The whole policy is a pure function of (catalog snapshot, read state, dismissals, policy revision, now), so it is testable without a UI.

## 4. Lock screen, widgets and secondary displays

- **Channel:** `memories`, LOW importance, no sound, no vibration, **no badge**, `VISIBILITY_PRIVATE`. No heads-up. No DND bypass.
- **Public version:** "A memory from 2019" / "Tap to look." No cover, no thumbnail, no big picture, no person, no place, no count. This is fixed, not a setting; a "show more on the lock screen" option would be a new privacy decision.
- **No prefetch for a notification's cover.** The notification carries no media, so there is nothing to leak and no data cost.
- **Re-resolve at tap.** A story can be suppressed or deleted between post and tap. The tap lands on Memories with "That memory isn't here now."; it never opens a stale title.
- **Expiry:** 24 hours. Opening the story in-app cancels the notification.
- **Widget:** the home-screen photo is the default because the user placed the widget. A setting offers "Show date only". The widget never declares the keyguard category, so it does not appear on the lock screen. No person names in the widget label. No rotation during the day.
- **Secondary displays:** memories are hidden on a cover display (`HideMemoriesOnSecondaryScreen` analogue). A folded phone on a table should not show a memory to the room.
- **App switcher:** the story is visible in the task snapshot, like any photo app. We do not promise more; a future "hide in Recents" setting is a separate decision.

## 5. The My Eyes Only analogue

Snapchat's My Eyes Only is a private vault with a passcode and wrapped key material. Gallery has **no vault**, and this section does not invent one.

- The analogue is the **Locked** space already named in the spec's folder privacy model: an optional, separately engineered encrypted space with its own cache, key and backup policy. It is not a Memories feature and is not in this slice.
- Until Locked ships: media in an excluded or locked source, in Trash, or in a hidden set is never a candidate, never a cover, never a count and never a notification.
- When Locked ships: its contents are **never** memory candidates. There is no override. The section does not offer "include locked photos".
- No "Private memories" label in the UI. Private is not a per-story switch.
- A shared device is handled by the lock screen and widget rules above, not by a second PIN inside Memories.

## 6. What is never resurfaced

| Category | Why |
|---|---|
| Screenshots, screen recordings | Utility images, often containing other people's messages and financial or health information |
| Documents, receipts, whiteboards, pages | Text is sensitive; these are work, not memory |
| Undated media | The added date is not a capture date; an anniversary would be invented |
| Trashed items | The user has already decided |
| Hidden, excluded or locked sources | The exclusion is the promise |
| Partial-access photos not granted | Gallery cannot see them; it must not imply them |
| Photos in a hidden date range | Explicit user rule |
| Photos in a hidden-media set | Explicit user rule |
| A hidden person as a subject, name, cover or stat | Identity suppression is absolute; a group story may survive without them |
| AI-generated images and derivatives | A derivative is not a memory of a moment |
| Exported copies and duplicates | The same moment should not appear twice; dedupe by content identity |
| Items removed from a story | The user edited that story; other stories may still use them |
| Items whose only origin is a web download with no capture date | Same reason as undated media |

**Sensitive inferences are never used at all**, not merely hidden: no home/work labels, no relationship words, no medical or bereavement inference, no "last photo", no "N years since…" life-event cards, no face aging, no holiday or birthday assumption. If a card needs one of these to be interesting, the card is not made.

## 7. Failure and edge cases

| Situation | Behaviour |
|---|---|
| Two hidden ranges overlap; one is removed | The photo stays hidden; the other range still covers it |
| A person is hidden after a story was generated | Subject, name, cover and stats are recomputed; the story survives only if enough members remain and the title can be neutral |
| A person is hidden while their story is open | The item/story re-checks on the next frame or open; it closes with "This memory has changed." No half-redacted frame is shown |
| A stored cover is suppressed | Cover falls back to a passing member; the story does not fail |
| The only unseen item is hidden | Seen count is recomputed after the gate; no "1 new" |
| Photo replaced on disk (new revision) | `dedup_key_at_seen` differs, so it is unseen again |
| Photo edited (recipe) | Same media id; seen state is kept |
| SD card removed | The story drops if fewer than the minimum readable members remain; the page shows a source line, not broken cards |
| Photo access revoked | The section shows the access panel, not stale covers. Cached pixels are not drawn when the grant is gone |
| Time zone changes | Capture-local day is immutable; no card moves |
| 29 February | Matches 29 February only; no 28 February substitution; no card in a non-leap year if nothing exists |
| Deep link to a suppressed story | Lands on Memories with the neutral expired copy; no title, no reason |
| Notification tap after suppression | Same neutral copy; notification is cancelled |
| Widget refresh after suppression | Next refresh shows "No memory today."; no stale cover |
| A group story loses one of three people | Below three remaining members, the card drops |
| Annual stats after a hide | Counts, places and people are recomputed without the hidden item |

## 8. Consent and model dependencies

| Dependency | Off or missing | Effect |
|---|---|---|
| Photo access | Revoked or partial | Only granted photos; access panel when none; coverage line when partial |
| Face grouping | Consent off | No person or two-person stories; date and place stories still work |
| Face model pack | Missing | Same as consent off, with the honest "Model not downloaded" state where relevant |
| Visual search pack | Missing | No themes or similar shots; date and place stories still work |
| OCR / documents | Missing | No effect; documents are excluded anyway |
| Offline gazetteer | Missing | Places become unknown; a trip can still exist as "12–19 December 2023" with no place name, or not at all |
| Location in EXIF | Absent | No place card; no "unknown place" |
| Network | Never used | The section is complete offline; nothing is uploaded |

## 9. Data, telemetry and retention

- **Local only.** No uploads, no accounts, no sync. Read state, impressions, dismissals, hidden rules and story records live in the local catalog.
- **Clear what you've seen** deletes read state and impressions, not photos or rules. It is confirmed and not undoable, because it only removes convenience.
- **Hidden rules** persist until removed. Removing a range is immediate and undoable.
- **Telemetry** is aggregate and content-free: `memories.open`, `memories.story_open[type]`, `memories.hide[scope]`, `memories.not_now[type]`, `memories.notification[posted|opened|expired]`, `memories.widget[shown|opened]`. No story id, person id, place name, media id or query text, ever.
- **Pruning:** impression and dismissal rows can be pruned after one year; read state is kept while the story exists.
- **Export/delete:** the existing Privacy & data export/delete covers the catalog. Memories adds no hidden store of its own beyond the tables above.

## 10. Audit checklist

A reviewer should be able to answer yes to every line.

1. Every read path in §1 calls the same gate; a second query that bypasses it does not exist.
2. A suppressed photo cannot appear in membership, cover, title, count, story, notification, widget or deep-link result.
3. Removing one of two overlapping hidden ranges does not un-hide the photo.
4. Hiding a person removes the subject, the name, the cover and the stats, not just the membership.
5. Seen counts are computed after the gate.
6. A notification and a widget re-resolve after suppression.
7. No hidden count is shown anywhere.
8. No locked, excluded, trashed or undated media enters a candidate set.
9. No inference label (home, work, relationship, occasion, loss) is stored or displayed.
10. The section works fully offline, and a network trace during a walk shows no requests.
