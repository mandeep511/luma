# Memories: copy

Terse, factual, human. The app speaks in its own voice, never the user's. No manipulation, no sentiment the photo has not earned, no invented names.

Voice base: [`../empty-edge-states.md`](../empty-edge-states.md) §1. Dates en-GB. Sentence case. No exclamation marks, no emoji, no "we".

## 1. Naming

| Thing | Name | Never |
|---|---|---|
| Section | Memories | Moments, Highlights, For you, Throwbacks |
| One item | a memory | a story, a reel, a collection |
| Full-screen view | the memory (in copy); "story" only in engineering | player, slideshow |
| Person view | Over the years | Then and now, Through the years, Growth |
| Place comparison | Then and now | Before/after, Time travel |
| Dismiss | Not now | Maybe later, Snooze |
| Remove | Hide this memory / Remove this photo | Delete, Discard |
| Turn off | Turn off On this day | Disable |

## 2. Card kickers, titles, meta

The kicker names the basis. The title names the thing. The meta gives the facts. If the basis cannot be stated, the card is not made.

| Type | Kicker | Title | Meta |
|---|---|---|---|
| On this day | On this day | 14 November 2021 | 3 photos · Goa |
| On this day, no place | On this day | 14 November 2021 | 3 photos |
| Weekend, recent | Last weekend | 6–8 November 2026 | 18 photos |
| Weekend, older | September 2025 | 12–14 September | 18 photos |
| Month | October 2025 | October | 42 photos · 6 places |
| Year | The year | 2023 | 212 photos · 9 places |
| Person | Over the years | Asha | 2016–2025 · 34 photos |
| Pet | Over the years | {pet's name} | 2019–2025 · 28 photos |
| Then and now | Then and now | Goa | 2016 and 2024 · 8 years apart |
| Trip | Trip | Goa, 12–19 December 2023 | 86 photos |
| Place | Place | Goa | 2021–2025 · 212 photos |
| Theme, confident | Theme | By the water | 24 photos, 2019–2025 |
| Theme, unsure | Theme | Photos from 2019–2025 | 24 photos |
| Annual | The year | 2025, in review | 1,842 photos · 37 places · 9 people |
| Similar shots | Similar shots | Four frames, one evening | 24 August 2023 |
| Two of you | Two of you | You and Asha | 2019–2025 · 18 photos |

Rules:

- A person card uses the name the user gave. An unnamed cluster never gets a card; there is no "Person 4" and no "Someone".
- A theme title comes from a closed six-item vocabulary. Below the confidence floor, the title is the neutral date range.
- No possessive "your" in a title. "2025, in review", not "Your 2025".
- No "N years since…" cards. A person title is the name, not "Asha, 9 years".
- Ranges use an en dash: 2016–2025, 12–14 September.
- "8 years apart" only when the years differ by 8. If one photo is undated, no comparison.

## 3. Story

| Element | Copy |
|---|---|
| Counter | 3 of 12 |
| Reason, anniversary | On this day · 5 years ago |
| Reason, person | Asha · 2018 |
| Reason, trip | Goa · 12–19 December 2023 |
| Reason, theme | By the water · 2019–2025 |
| Caption, title | 14 November 2021 |
| Caption, meta | Goa · 3 photos |
| Play / pause (P1) | Play · Pause |
| Start over | Start over |
| End headline | That's all 12. |
| End body | 12 photos from 14 November 2021. |
| End action | Open 14 November 2021 in All |
| End secondary | Done |
| Related shelf | More from 2021 · More in Goa · More with Asha |
| Item gone | 1 photo is no longer available. |
| Story changed | This memory has changed. |

The reason is the first line of the caption band and is never abbreviated. It is also what **Why this** repeats.

## 4. Card sheet and editing

| Row | Label | Supporting |
|---|---|---|
| Why this | Why this | Because these photos were taken on 14 November 2021. |
| Why this, person | Why this | Because you named Asha, and these photos span 9 years. |
| Why this, theme | Why this | Grouped by what is in the photos. |
| Cover | Change cover | Choose a cover |
| Title | Edit title | Name this memory |
| Remove item | Remove this photo | It stays in All; this memory keeps the rest. |
| Hide story | Hide this memory | It won't appear again. The photos stay in All. |
| Hide photos | Hide these photos | These photos won't appear in any memory. |
| Dismiss | Not now | Hide this for a while |
| Person | Hide a person | Opens People's hidden list |
| Date | Hide a date range | Photos in these ranges stay in All. |
| Type | Turn off a type | You can turn it back on any time. |

The three examples are patterns, not a closed list. **Why this** always names the window, the person, the place or the theme in one sentence, using only facts the catalog holds. It never explains a ranking.

Confirmations and feedback:

- "Hidden from Memories" + Undo.
- "These photos won't appear in Memories" + Undo.
- "Removed from this memory" + Undo.
- "Cover changed" + Undo.
- "Saved" (title) is not a snackbar: the sheet closes and the new title is already visible in place.
- No destructive red, no dialog. Everything here is reversible.

## 5. Empty, partial, error

| State | Headline | Body | Actions |
|---|---|---|---|
| Empty today | Nothing from today, yet. | Photos from earlier years appear here on their date. Today's photos will be here next year. | Open today in All · How memories work |
| Empty, none at all | No memories yet. | Memories need dated photos and a little time. Everything you have now is in All. | Open All · How memories work |
| Partial coverage | Built from the 4,200 photos Gallery can read so far. | More may appear as photo understanding catches up. | Coverage |
| First build | Looking through 8,240 photos for 14 November. | — | — |
| Source unavailable | 1,630 photos are on the SD card. | Memories from it appear when it's back. Nothing is lost. | Sources |
| Error | Gallery couldn't read your memories just now. | Your photos are unchanged. Dates and folders still work. | Try again |
| Expired link | This memory isn't here now. | It may have been hidden, or its photos moved. Other memories are in Memories. | Open Memories · Open All |
| Person under three years | Asha appears in 2 years. A timeline starts at 3. | — | See all photos of Asha |
| Semantic types off (P1) | Only dates so far. | People, places and themes appear when photo understanding is on. | Turn on understanding · Not now |
| Widget | No memory today. | — | Tap opens Memories |

Never: "No memories to show" without saying why; "You're all caught up" (there is nothing to catch); "Check back later" (the app does not issue homework); "Something went wrong".

## 6. Settings › Library › Memories

| Element | Copy |
|---|---|
| Page title | Memories |
| Lead | Memories are built on this phone from your photos' dates, places and people. Nothing is uploaded. |
| Section | What appears |
| Types | On this day · Weekends · Months · Years · People · Places · Themes · Then and now · Annual recap |
| Type switch off | Turn off On this day / You can turn it back on any time. |
| All line | Show on All / One line above your photos when there's a memory from today. |
| Section | Reminders (P2) |
| Reminder switch | A quiet reminder / One memory a week, at most. It never makes a sound. |
| Quiet hours | Never before 9am or after 8pm. |
| Section | Hidden |
| Hidden dates | Hidden dates / Memories skip photos taken in these ranges. |
| Add range | Add a range / Start · End |
| Range note | Photos in these ranges stay in All. |
| Hidden people | Hidden people / Opens People. One list for both. |
| Hidden photos (P1) | Hidden photos / 3 photos / Review |
| Section | History |
| Clear seen | Clear what you've seen / Memories will open from the start again. Photos aren't changed. |
| How it works | How memories work / Dates, places, people and themes, and what is never included. |

The hidden list shows rules, not counts of suppressed memories. A count would tell the user something exists that the app is refusing to show.

## 7. Notifications and widget

Opt-in is off. Nothing is posted before the user turns it on.

| Element | Copy |
|---|---|
| Settings row | A quiet reminder |
| Permission sheet title | Show a quiet reminder? |
| Permission sheet body | Gallery can remind you about one memory a week. It never makes a sound, and the lock screen only says "A memory from 2019". |
| Permission actions | Not now · Turn on |
| Notification title | A memory from 2019 |
| Notification text | 4 photos from 12 November 2019. |
| Lock screen (public) | A memory from 2019 / Tap to look. |
| Annual title | 2025, in review |
| Annual text | 1,842 photos. Tap to look back. |
| Annual public | A year in review / Tap to look. |
| Expired tap | Opens Memories. "That memory isn't here now." (no title, no name) |
| Widget label | Memory |
| Widget empty | No memory today. |
| Widget setting | Show date only / Hides the photo from the widget. |

Notified types: On this day and the annual recap only. Never a person story, never a place name, never a cover, never a count. At most one a week, at most one a day, never 20:00–09:00.

## 8. Dates, numbers, plurals

- Full date: "14 November 2021". No ordinal, no comma. Short date in a rail: "Nov 2021".
- Range: "12–14 September 2025". Cross-month: "28 February – 3 March 2024".
- Years: "2016–2025", "8 years apart".
- Counts: "1 photo", "3 photos"; tabular figures; never "1 photos".
- Places: the resolved name only ("Goa"), never coordinates, never "home" or "work".
- People: the user's name; "{name} and you" only in the two-person card, and only when "This is me" exists.
- Relative time only in the story reason ("5 years ago"); card titles are absolute.
- "On this day" is lower-case "this"; it is a prepositional phrase, not a title.

## 9. Words we do not use

| Never | Because |
|---|---|
| memories you'll love | The app does not know what you will feel. |
| relive, revisit the magic, blast from the past, throwback | Nostalgia as a product voice. |
| wrapped, recap season, your year in photos | Campaign language. |
| journey, chapter, story of your life | The app is not narrating a life. |
| AI-curated, personalised, smart memories | The basis is dates and your own names, not a personality. |
| we thought you'd like, don't miss, N memories waiting | Engagement bait. |
| your vibe, your persona, top smile | Inference presented as fact. |
| Oops, something went wrong, failed | The voice rules in empty-edge-states §1. |
| last photo of… | An inference about loss. |
| home, work, holiday, celebration | Inferred life labels. |

Use instead: "memory", "photos", "on this day", "over the years", "then and now", "hide", "turn off", "not now", "nothing is uploaded", "the photos stay in All".
