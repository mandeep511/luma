# Settings

Design spec for Gallery's Settings: information architecture, key pages, patterns, the complete settings inventory, copy, states, motion, accessibility and the Compose performance contract.

- Prototype: `design/explorations/settings/index.html` (open over HTTP, for example the explorations server on `localhost:8765/settings/`). Light and dark, three IA directions, eight deep-link entry points, working search over the full index.
- Single source of truth for every setting: `design/explorations/settings/registry.js`. The inventory table in §9 is generated from it with `node design/explorations/settings/inventory.js`; regenerate rather than hand-edit.
- Reads with: `docs/brief.md`, `design/explorations/CREATIVE_BRIEF.md`, `docs/spec.md` (screens 18–23), `docs/architecture/ml-runtime.md` §2.5, §4, §15, `docs/architecture/telemetry.md` §9, §10, §12, `docs/architecture/generation-providers.md` §3, §4, `docs/research/ai-image-provenance.md` §6, `docs/design-system.md`.

## 0. The problem, and the answer in one paragraph

The founder wants every behaviour configurable and an app that stays uncluttered. Most apps answer that with a long list of switches. Gallery answers with a studio: six rooms with plain names plus About, a root page that reads as a short status report rather than a menu, a search that finds any of the 89 stored settings by its words, its synonyms or its values, and deep links that land you on the exact row from anywhere in the app, highlighted, with a one-tap way back to what you were doing. Depth exists (provider detail, a battery threshold you can drag, an OTLP exporter) but it sits one or two levels down and never on the way to the common things. Smart defaults explain themselves in their subtitle, so most people never open Settings, and the people who do can tell at a glance what is true now.

## 1. Information architecture

### 1.1 Directions explored

All three are live in the prototype (panel › Direction).

| | A · Studio (recommended) | B · Essentials + index | C · Map |
|---|---|---|---|
| Root | Status sentence, 6 rooms + About, each with a live one-line summary | 5 inline controls (theme, photos per row, only while charging, diagnostics level, where previews are made), then every setting A to Z | "Most settings live where you use them": three place cards (All, editor/share, Wardrobe) and the global rooms |
| Strength | Obvious top level; the root tells you what is true now; related settings stay together | Fastest path for the five most-touched settings | Calmest root; strongly contextual |
| Weakness | One extra tap for the five common settings (search and deep links remove most of it) | The A–Z list puts unrelated things side by side and makes the root a cockpit of ~110 rows; picking "the five" is arbitrary and will drift | You must already know where a behaviour lives; privacy and spending need one auditable place, and C scatters them |
| Verdict | Recommended | Rejected as the root; its useful idea (common controls without navigation) survives as inline search toggles | Rejected as the root; its useful idea (settings live in context) survives as deep links and "Change" shortcuts |

**Why A.** It is the only direction where the top level is obvious to a newcomer, auditable for privacy and money, and still calm. The status sentence and the live summaries turn the root into something worth glancing at, which is what makes it "more intuitive than Apple": you learn the state of the app before you look for a switch. B and C each solve one half of the tension and fail the other; A borrows their best parts (inline toggles in search results from B, contextual entry points from C).

### 1.2 Rooms (top level, recommended)

Order follows frequency of visit and then consequence: how it looks, what it shows, what you do to photos, what the AI does, what the optional AI costs, what leaves the phone.

| # | Room | Icon (LumaIcons) | Live summary on the root (examples, exact templates in §8) | Contains |
|---|---|---|---|---|
| 1 | Appearance | half-filled circle | Match Android · 4 per row | Theme, viewer background, header light, photos per row, thumbnail shape, places with dates, motion, haptics, date snapping |
| 2 | Library | photo stack | 3 sources · trash keeps 30 days | Sources (page), photo access, excluded folders (page), .nomedia, sort, new photos, bursts, screenshots, folder sort and layout, trash |
| 3 | Editing & sharing | crop | Keeps originals · removes location when sharing | Done behaviour, export format/quality/details/location/folder, crop helpers, pinned ratios, share defaults |
| 4 | AI & search | sparkle | Search ready · 48,210 photos indexed | Readiness header, Photo understanding (page: background indexing, battery threshold), text reading, object actions, People & faces (page), Anticipate actions, AI info (page), Fine-tuning (collapsed: search precision, model downloads, models page) |
| 5 | Wardrobe | hanger | OpenRouter · $0.84 of $5.00 this month | Image generation (page: providers, spending, behaviour, disclosure, activity), Reference photo (page, spec screen 23), whose wardrobe, look for clothes in new photos |
| 6 | Privacy & data | shield with tick | Diagnostics stay on this phone · 2.1 MB | Promise header, diagnostics level, own collector (page), export, delete, recent searches, storage summary → Storage & cache (page), cross-links to face data, provider keys, generation activity |
| — | About Gallery (footer row) | info circle | Version 0.1.0 | Version (7 taps → Labs), licenses (page), privacy summary, reset all settings, Labs (hidden) |

Six rooms plus About is seven rows. Storage & cache is a child of Privacy & data because "what Gallery keeps on this phone" is the same question as "what Gallery knows about me"; the Privacy page surfaces it as a summary row with a bar so it is never more than two taps away, and search finds it directly.

**Naming rules.** Plain nouns a user already uses: "Library", not "Sources & indexing"; "AI & search", not "Intelligence"; "Photo understanding", the term screen 18 already uses, not "Indexing". "Image generation" is kept because spec screens 19 and 23 reference "Settings > Wardrobe > Image generation" and "Settings > Wardrobe > Reference photo".

### 1.3 Root page

```
 36dp  status bar
 36dp  top padding
 36dp  "Settings"                     Display 32/36 Newsreader, start-aligned, 16dp margin
 16dp
 48dp  [Q  Search settings        ]   open query field, 1dp outline baseline (accent when focused)
 24dp
 ~56dp Search is ready. 48,210 photos understood, 312 more today.
                                       Section 21/28 Newsreader; first clause content, rest secondary
  8dp
 44dp  3 settings changed from default   (text button, bronze, only when n > 0)
 12dp
 72dp  (o) Appearance                  6 room rows: 40dp icon well, label 16/22, summary 14/20
          • Match Android · 4 per row
 ...
 16dp
 72dp  (i) About Gallery
 16dp
 16dp  Gallery 0.1.0                   caption, secondary
 96dp  bottom inset
```

The status sentence ("glance") has one job: say the one thing about the app's state worth knowing. Priority, highest first: understanding off; photos waiting for a charger; photos still being understood; all understood. Action links under it appear only when they apply: "N settings changed from default" (opens Changed settings), "Change when it works" (deep link to the battery threshold, only while photos wait), "Close to your preview limit" (only at ≥ 80% of the monthly limit). Never more than three links; usually zero or one.

### 1.4 Search

- **Field.** The root search field (not the dock AI Search; Settings is a child task, so the dock is absent). Placeholder "Search settings". Clear button appears when there is text. Esc/Back clears first, then leaves.
- **Index.** Every setting row, every action, and every page title, built once off the main thread from the registry. Each entry matches on: label (weight 12 starts-with / 9 word-start / 5 contains), synonyms (7: "dark mode" → Theme, "api key" → providers, "telemetry" → Diagnostics data, "bin" → Trash), option labels (4: "Wi-Fi" finds Send queued previews), and path, subtitle or explanation (2). Stop words ("the", "my", "on", "turn", "change", "stop", "use", "using") are dropped from the tokens, while the whole phrase is still matched against labels and synonyms, so "turn off ai" finds Understand my photos, so "stop using battery" finds the battery threshold first. Results: up to 12, best first, ties in registry order.
- **Result row.** Caption path ("AI & search › Photo understanding"), label with matched characters highlighted (bronze, underlined; colour is never the only cue), current value on the second line, and for switches an inline switch so the most common search intent ("turn X off") finishes without leaving search. Tapping a row deep-links to the setting with the highlight (§1.5).
- **Empty.** "No setting matches “{query}”" + "Try a simpler word, like one of these." + chips: battery, dark, location, API key, storage.
- **Hidden settings.** Labs items are searchable only after Labs is on.

### 1.5 Deep links ("Change" from anywhere)

**Route.** `SettingsRoute(key: SettingKey, from: ReturnLabel)`. In-app only (Navigation 3 `NavKey`); notifications use an explicit `PendingIntent` to the same route. Never exported as a URL scheme, so other apps cannot drive Settings.

**Landing behaviour.**
1. The setting's page opens directly (one push), not the root. Ancestors are not stacked: system Back and the app-bar back return to the caller in one step.
2. A breadcrumb under the title, "In Settings › Wardrobe", lets the person explore upward; tapping a segment replaces the stack with that path, keeping the caller underneath.
3. The page scrolls so the row is centred; if the row is inside a collapsed section, that section opens.
4. Highlight: a sand wash (opacity 0.9 → 0 over 2600ms, holding for the first 55%) and a 2dp bronze ring that fades in, holds and fades. TalkBack focus moves to the row, which announces normally, preceded once by "Opened from {caller}".
5. A floating return pill, "‹ Back to {caller}", sits 24dp above the gesture area, centred, 44dp high (48dp hit area), for the life of the page.
6. When the caller's intent is itself a change (the Finish now notification's "Only while charging", offered after the first full index), the change is applied first, the page opens on it, and a snackbar confirms with Undo: "Now works only while charging · Undo".

**Entry points** (all in the prototype panel; full list in the "Deep-linked from" column of §9):

| From | Trigger copy | Lands on |
|---|---|---|
| Queued preview chip on an outfit | Change | `gen.queue_network` |
| Queued preview notification | Network settings | `gen.queue_network` |
| Indexing foreground notification | Only while charging (applies, then shows) | `ai.charging_only` |
| Search coverage line | Change | `ai.battery_floor` |
| Generation choice, key rejected | Open provider settings | `provider.api_key` with inline error |
| Cost check card | Change limit | `gen.ask_above` |
| Reference sheet | Manage in settings | Reference photo page, `reference.include_default` |
| All › View options | More in Settings | `appearance.grid_columns` |
| Viewer › Details › AI info | AI info settings | `ai.prov_marker` |
| Folders › folder menu | Exclude (then "Manage excluded folders" in the snackbar) | `library.excluded` |
| Model download prompt | Change | `ai.model_downloads` |
| People first open | Set up | `ai.faces` |

## 2. Key pages

All child pages share this frame:

```
 56dp  app bar: back (48dp), title (sans 18/24, fades in after 36dp of scroll), overflow (48dp, only if the page has settings)
       hairline under the app bar fades in with the title (opacity only)
 32dp  page title, Headline 26/32 Newsreader, 16dp margin
 ~20dp breadcrumb (deep link only), caption, bronze links
 ~40dp lead, body 14/20 secondary, max 360dp wide (one or two sentences, only when the page needs framing)
       sections: label 14/20 sans 500 secondary, 28dp above / 6dp below; rows; optional footnote caption 12/16
 96dp  bottom inset (room for the return pill)
```

Rows are flat on the canvas, not inside `LumaRowGroup` cards. Section labels and spacing do the grouping; cards around every group would turn a settings page into the "SaaS card kit". `LumaRowGroup` stays available for Diagnostics, where groups are status panels.

### 2.1 Appearance

- **Theme** (`LumaThemePicker`, new): three 3:4 preview tiles, 12dp gaps, full width minus margins: Match Android (diagonal light/dark split), Light, Dark. Selected: 2dp bronze inner ring and a 20dp bronze check badge bottom-right; not colour alone. Changing applies immediately (whole-app theme swap, the one intentional full repaint).
- Viewer background (sheet): Always dark (default, "Photos read best on a dark surround") / Match theme.
- Soft light in headers (switch).
- **Photos per row** (`LumaGridDensityPicker`, new): live 132dp preview of the real grid shape above a 4-segment control (3 / 4 / 5 / 7). Subtitle "{n} per row. Pinch the grid to change it any time." The preview changes column count only; tiles are not recreated.
- Thumbnail shape (segmented): Square / Whole photo.
- Places next to dates (switch, subtitle shows the real format "24 Aug 2026 · Goa").
- Motion (sheet): Match Android / Less motion. Haptics (switch). Gentle date snapping (switch).
- Footnote: "Text size follows your Android display settings."

### 2.2 AI & search

- **Readiness header** (`LumaReadinessHeader`, new; built from `LumaProgressRing`): 56dp ring (4dp stroke, divider track, bronze progress), then "Search is ready" (Section 21/28 serif), "48,210 of 48,522 photos understood", and one state line: "312 left · working when you're not using Gallery" / "312 left · waiting for a charger" / "Photo understanding is off". Figures tabular.
- Understanding: Photo understanding (page) · Read text in photos · Text languages · Things you touch in the viewer.
- People: People & faces (page). Speed: Anticipate actions. AI-made images: AI info (page).
- **Fine-tuning** (collapsed section, `LumaMoreSection`, new): a 56dp header row "› Fine-tuning · 3 settings" with a change dot if anything inside differs from default. Contains Search precision, Download models, Models on this phone. This is where depth goes so the common page stays short.

### 2.3 Photo understanding and the battery threshold

```
 Understand my photos                                  [switch]
 Search, Documents and Find similar need this. Runs on this phone.

 When it works
 Keep going after you leave Gallery                    [switch]
 Works quietly in the background. Finish now shows progress in notifications
 Only while charging                                   [switch]
 On battery, keep going above
   Keeps going until 50%, then waits for a charger.    Title 18/24 serif; second clause secondary
   (until the first full pass has finished: "The first pass waits for a charger. After that, keeps going until 50%.")
   ┌────────────────────────────╂────────────────┐▌   64dp battery body, 16dp radius, 1.5dp outline, 6x20dp nub
   │////floor////│////waits/////┃(50) keeps going│     0–20%: denser hatch (always waits: battery saver/low)
   └─────────────────────────────╂───────Now 78%─┘     20%–threshold: light hatch; threshold–100%: sand fill
   0%     20%              50%            80%  100%    tick captions 12/16
   ▨ Waits for a charger                ▢ Keeps going   legend (not colour alone: hatch vs fill)
   Now 78%. The last 312 photos finish in about 6 minutes.
 Finish now while charging
 312 photos left · about 6 minutes
 Footnote: It always pauses while you use Gallery, when the phone is warm, below 20% battery, and when battery saver is on.
```

`LumaBatteryThreshold` (new). Why not a slider of numbers: the question a person is answering is "how much of my battery may this use", so the control is a battery; the region that will be spent is filled, the region kept is hatched, and the current charge is drawn on it, so 50% visibly means "it may use the 28% between now and half". 

- Range 20–90%, 10% detents (the governor already stops below 20%, ml-runtime §4.5, so 0–20 is drawn as a fixed floor and is not selectable). Drag anywhere on the body or the 28dp knob; the knob shows the value in 10sp semibold bronze.
- Each detent crossing: SEGMENT_TICK haptic (`LumaHaptics` Detent), knob pulses scale 1.0 → 1.2 → 1.0 over 140ms.
- The sentence and estimate update only when the value crosses a detent.
- The first full index always waits for a charger; this control governs top-ups after it completes. Until then the sentence carries the first-pass clause (§8 copy) and the estimate counts only charging time.
- Disabled when Only while charging is on: whole control at 45% opacity, not focusable, sentence becomes "Waits for a charger. Turn off Only while charging to use the battery too."
- Charging now: estimate reads "Charging now, so it's working. 312 photos left, about 6 minutes."
- Accessibility: `Modifier.semantics { progressBarRangeInfo(50f, 20f..90f, steps = 6); stateDescription = "Keeps going above 50 percent"; setProgress { … } }`; volume/arrow keys step 10; Home/End go to 20/90.

### 2.4 Image generation (Wardrobe › Image generation)

Order from §4.1 of generation-providers.md, with these changes: the upload line reads "Item cutouts, and your reference photo when you include it" (G10/DG10), and spending is written as a sentence.

1. **AI previews** (master switch). Off: everything below hides and one note reads "AI previews are off. Collages, cutouts and the rest of Wardrobe still work. Your providers and limits are kept."
2. **Where previews are made** (`LumaRouteSummary`, new): icon + one line ("This phone first" / "Online first, with OpenRouter") + reason ("Free and private. About 3 minutes each, and it uses battery." / "Preferred in settings. Previews cost money and need a connection." / "This phone can't make previews itself, so online providers are used.").
3. Prefer an online provider over this phone (switch). Not eligible (D6): shown on and disabled, subtitle "This phone can't make previews itself (needs 12 GB of memory), so online providers are used."
4. **Providers** (`LumaReorderList`, new): 72dp rows, 28dp numbered circle (order of trying; numbers are a real sequence), name (+ "not encrypted" tag for LAN), status line with a shape-coded dot (filled = ready, ring = offline/off, diamond = problem, slashed ring = unavailable) and text ("gemini-3.1-flash-image · Ready · $2.31 left", "192.168.1.20:8188 · Offline now", "Key rejected · tap to fix"), 48dp drag handle. "This phone" is pinned first when local is preferred and eligible, otherwise last, and has no handle. Keyboard/TalkBack: handle accepts Up/Down; custom actions "Move up", "Move down"; announcement "OpenRouter moved to position 1".
5. Add provider (action row, opens the add sheet, §2.5).
6. **Spending** (`LumaSpendSentence`, new):
   - "Ask me before a preview costs more than **$0.25**." (`gen.ask_above`, default $0.25)
   - "Stop for the month at **$5.00**." or "No monthly limit. **Set one**" (`gen.monthly_cap`). The first-use offer opens the money sheet with $5.00 already selected: primary "Set $5.00 limit" (one tap), quiet "No limit", and the person can pick another preset or step the value first.
   - 6dp meter (scaleX = spent / limit) and "$0.84 spent this month · resets 1 Nov · counted on this phone".
   - Values are dotted-underlined bronze buttons (48dp hit area) that open the money sheet: large tabular value with −/+ steppers ($0.05 for the threshold, $1 for the limit) and preset chips ($0.10 / $0.25 · default / $0.50 / $1.00; No limit / $2 / $5 / $10 / $20). Save / Cancel.
7. When something changes: Switch automatically when a provider fails (off; "Off: Gallery asks first. It never changes what you asked for.") · Send queued previews (segmented Wi-Fi only / Any network) · Tell me when a preview is ready.
8. What is sent: What gets uploaded (disclosure sheet) · Upload size · Require screen unlock to use keys · Activity (page).
9. Footnote: "Gallery goes online only when you make a preview or download a model, and to send diagnostics if you set up your own collector."

**Provider detail.** Title = provider name; lead = status dot + status text. Connection: Address (read-only for presets; lock/unlock glyph + "Encrypted"/"Not encrypted"), Server on my network (LAN only, read-only record of the one-time confirmation), API key (masked `sk-or-v…7f3a`, trailing "Replace"/"Add"; inline error when arrived from a rejected key: "OpenRouter rejected this key at 14:02. Replace it, then test again."), Test connection ("Last checked today 09:12. Never generates an image." + the check sequence below it). Model: current model + capability badges, opens the model sheet (filter chips Edits images / Several images / Cheapest first; rows show price, time, badges, "Recommended for outfit previews" only when ≥ 3 references verified; text-only models listed but disabled with "Can't use your clothes, only words"). Limits: Limit for this provider (money sheet; default "Uses your overall limit ($5.00)"), Use this provider (switch). Remove provider (destructive).

### 2.5 Add provider sheet

Bottom sheet, max 88% height, `LumaBottomSheet`:

1. Title "Add provider". 
2. API format `LumaSegmentedControl`: OpenAI-compatible · OpenRouter (default) · Gemini.
3. Schema note (sand note block, 14dp radius) with a link, changing with the format:
   - OpenAI-compatible: "Your server should accept `POST /images/generations` and `POST /images/edits` (multipart `image[]`) and return `b64_json`." Link: OpenAI Images guide.
   - OpenRouter: "Uses the OpenRouter Images API. Gallery checks which inputs each model accepts before sending anything." Link: OpenRouter image docs.
   - Gemini: "Uses Gemini's `generateContent` with images sent inline. Up to 14 references, depending on the model." Link: Gemini image generation.
4. OpenAI-compatible only: chips OpenAI / My own server.
5. Fields (label above, help below, error below): Name (own server only), Address (prefilled and read-only for presets), API key (password field with show toggle; "(optional)" for localhost and LAN; help "Stored encrypted on this phone. Never in backups or logs."). Own server only: checkboxes "Server edits images", "Accepts several images · Outfits need it".
6. Address classes (`NetworkPolicy`, §3.2): https → help "Encrypted"; localhost → "This phone · not encrypted, stays on the phone"; LAN (RFC 1918, `.local`, 100.64/10) → help "Your network · not encrypted" and the confirmation card "This is a server on your network. It isn't encrypted, so anyone on the same Wi-Fi could see what's sent. Gallery asks once. [ ] It's mine. Use it without encryption." (Test is disabled until checked); public http → error "Use https:// for servers on the internet. Plain http:// works only on your own network."
7. Actions: Test connection (secondary; enabled when the address is valid and a key is present or optional) and Add provider (primary; enabled after a passing test). Test runs the check sequence in the sheet.

### 2.6 Test connection result states (`LumaCheckSequence`, new)

Rows are created once, then each step's icon, text and detail update in place. 22dp status circle + body 14/20 + optional caption.

| Step | Running | Pass | Fail / warn |
|---|---|---|---|
| Reach | "Reaching openrouter.ai…" | "Reached openrouter.ai" | "Can't reach openrouter.ai" · "Check the address, or try again on another network." (stops) |
| Key | "Checking the key…" | "Key accepted" | "Key rejected" · "Paste the key again, or make a new one with the provider." (stops) |
| Account | "Checking your balance…" (OpenRouter) / "Checking your account…" | "$2.31 remaining" / "Account found" + OpenAI org-verification note / "Nothing to check" | Warn: "$0.40 remaining" · "OpenRouter needs more than $1.00 for paid previews." + "Add credit ↗" |
| Capability | "Checking what it can do…" | "Ready for outfit previews" + badges Makes images · Edits images · Several images | Own server, warn: "Makes images" · "Can't tell yet whether it accepts several images." + "Run a $0.01 test with sample images" (confirm dialog; uses built-in synthetic images, never photos) |

Icons: pending = hollow divider ring; running = ring with a rotating bronze arc (reduced motion: static half-opacity ring and the word in the text); pass = check on success tint; fail = "!" on error tint; warn = "!" on bronze tint. Never colour alone: every state changes the text. After the sequence: button label becomes "Test again" / "Try again"; provider status and "Last checked" update.

### 2.7 Wardrobe › Reference photo (spec screen 23)

```
 Reference photo                                         Headline
 Used only when you choose to see an outfit on you.     lead
 ┌──────┐ ┌──────┐ ┌ ─ ─ ─┐                            3 slots, 3:4, 12dp gaps, 12dp radius
 │ fig  │ │ fig  │ │  +   │                            quality badge on photo (e.g. "Head to toe")
 └──────┘ └──────┘ └ ─ ─ ─┘
 Full body  Face close-up  Second angle                  14/18 500
 12 Mar 2026 12 Mar 2026   Optional                      caption
 Replace Remove  Replace Remove                           13/16 bronze text buttons, 48dp hit height
 Include in previews by default            [switch]     "You can still switch it off for any preview"
 Suggest updating after                                  "12 months" → sheet Never / 6 / 12 / 24 months
 What gets uploaded                                      "Your reference and the item cutouts, only when included"
 (lock) Stored privately on this phone, encrypted, and not backed up. Your original photos aren't changed or linked.
 Remove reference                                        destructive; "Previews made on you can be removed too"
```

- Empty (no reference): only the empty state: dashed 120dp figure, "No reference yet", "Add a photo of you to see outfits on you. It's optional: collages, cutouts and flat-lays work without it.", primary "Add a reference" (opens screen 22). Nothing else is shown.
- Full body removed but other slots remain: footnote in error colour "Outfits can't be shown on you without a full-body photo." and Include is disabled with "Add a full-body photo first".
- Remove reference: dialog "Remove your reference?" · "Gallery deletes its private copy. Providers that already received it keep theirs under their own policy." · checkbox "Also delete 2 previews made on you" (off) · Cancel / Remove reference. Then snackbar "Reference removed" (or "Reference and 2 previews removed") with Undo; the file is purged when the snackbar ends.
- Slot Remove: immediate, snackbar "{slot} removed · Undo". Replace and Add open the picker (screen 22) and return here.

### 2.8 Privacy & data

1. **Promise header** (`LumaPromiseHeader`, new): "Your photos stay on this phone." (Section 21/28 serif) + "Gallery goes online only for three things you start yourself:" + three 52dp lines with icons: "Previews you ask for · Sent to the provider you choose", "Models you download · They never send anything back", "Diagnostics to your own collector · Only if you set one up". This is the plain-language version of generation-providers §3.3's "Network use" line.
2. Diagnostics: **Diagnostics data** (segmented Off / Basic / Full; subtitle "Numbers only, never photos, names or places. Stays on this phone." or "Nothing is recorded"; description under the control for the selected level: Off "Nothing is recorded", Basic "Speed, crashes and errors", Full "Everything Basic has, plus detail that finds slow screens") · Send to your own collector (page; "Off" / "Not tested yet" / "Sending every 6 hours to otel.home.arpa") · Export diagnostics file ("Save or share a .lumatel file") · Delete diagnostics data (destructive; "2.1 MB recorded since 2 Sep").
3. Search: Remember recent searches · Clear recent searches.
4. Storage: summary row "Storage & cache" · "Gallery uses 1.9 GB · Trash holds 1.2 GB" + 8dp stacked bar → Storage & cache.
5. Also about your data (cross-links, not duplicates): Face data → People & faces (highlights Delete face data); Provider keys → Image generation (highlights Require screen unlock); What previews sent → Activity.

Debug level is not offered here; it lives in Labs (telemetry §10).

**Your own collector** page: Collector address (text sheet; https, or http on localhost/LAN after the same one-time confirmation; help "OTLP over HTTP. Gallery sends to /v1/metrics and /v1/logs.") · Headers (secret; "For example a bearer token. Stored encrypted.") · Test connection (check sequence: Reaching host · Sending an empty batch · Ready, "The first batch sends on Wi-Fi within 6 hours."; nothing is ever exported before a pass, telemetry §9) · Send (Wi-Fi only / Any network; "Every 6 hours, when the battery isn't low") · Include phone model (off) · Reset install ID (confirm) · Stop sending and remove (destructive).

### 2.9 Storage & cache

```
 Gallery uses 1.9 GB                      Headline (tabular); "Measuring…" until sizes are known
 Your photos aren't counted here. They belong to their folders, not to Gallery.
 [██████████████████▓▓▓▓▓░░▒|]            14dp stacked bar, 2dp gaps; skeleton bar while measuring
 What Gallery keeps
 ■ Thumbnails              1.3 GB         10dp swatch · label · help · size (tabular, right) · action
   Rebuilt as you scroll   Clear
 ■ Models                  431 MB   Remove (destructive dialog)
 ■ Unsaved previews         96 MB   Clear
 ■ Saved previews           22 MB   (no action: "Kept until you delete them in Wardrobe")
 ■ Search and face index    21 MB   Rebuild (confirm)
 ■ Diagnostics             2.1 MB   (no action: "Never more than 8 MB")
 Still on this phone
 □ Trash · 38 items        1.2 GB   Empty (destructive, permanent)
 Limits
 Thumbnail space           Automatic → sheet Automatic / 256 MB / 512 MB / 1 GB
 Space for unsaved previews 500 MB → sheet 250 MB / 500 MB / 1 GB
 Footnote: Clearing never removes your photos.
```

- Measuring: sizes are computed on IO the first time the page opens; each size slot shows a 44dp skeleton line with a shimmer (translateX, 1400ms; static under reduced motion) and actions are disabled. When measured, skeletons cross-fade to values (opacity) in fixed-width slots, so nothing shifts.
- Clear: the button reads "Clearing…" and is disabled; then the size and bar update in place and a snackbar says "Cleared 1.3 GB". Thumbnails then grow back as the person scrolls.
- Trash is listed separately because it is user data, not cache: emptying it is permanent and gets the destructive dialog "Delete 38 items permanently?" · "This can't be undone. 1.2 GB is freed." · Delete permanently.

## 3. Patterns

### 3.1 Setting row anatomy (`LumaSettingRow`, new; wraps `LumaListRow`)

```
 16dp │ [leading] 16dp │ ● Label                         │ 16dp [trailing] │ 16dp
      │  24dp icon or  │   Subtitle (what is true now)   │  switch 52x32  │
      │  40dp well     │                                 │  chevron 24    │
      │  (root only)   │                                 │  value / action│
```

- Heights: 56dp single line, 72dp with subtitle (grows with font scale; never clips). Stacked rows (segmented, theme, grid, battery) put the control below the text with 10dp spacing, 12dp vertical padding.
- Label: Figtree 16/22 weight 450, content. Subtitle: body 14/20, secondary. Danger rows: label in `error`.
- Change dot: 6dp bronze circle before the label, 6dp gap; on the root and on link rows it means "something inside differs from default". TalkBack: appended "Changed from default".
- Whole row is the target (≥ 48dp), with the switch/segments reachable separately for switch access. Press: sand wash at 0.7 (opacity, 90ms in, 150ms out); hover 0.35; focus 2dp inset bronze ring. Disabled: label at 72% opacity in secondary, no press, reason in the subtitle.
- Trailing by type: switch (whole row toggles), chevron (opens page), nothing for sheet rows (the subtitle is the value; tapping opens the sheet), "Manage access ↗" for rows that open Android, a text button for in-row actions.

### 3.2 Explanation policy

1. The subtitle states the current effect in plain words, not the mechanism: "Keeps going until the battery reaches 50%, then waits for a charger", not "Battery threshold: 50%".
2. One sentence, at most ~80 characters, no "This setting…". If the label already says it, no subtitle.
3. Longer reasons ("why") live in three places only: the option descriptions inside a choice sheet; the long-press menu of the row; a page footnote when a behaviour is fixed (for example "It always pauses while you use Gallery…"). No inline (i) buttons.
4. Defaults explain themselves through the subtitle and, in sheets, a "Default" tag on the default option. "Recommended" is not used: the default is the recommendation.
5. Fixed behaviour is stated, not offered as a fake setting (for example exclusion always applies to search, People and Wardrobe; the 20% battery floor).
6. Never vague: errors say what happened and what to do ("Key rejected. Paste the key again, or make a new one with the provider.").

### 3.3 Reset to default and the changed indicator

- Per setting: long-press (or right-click / keyboard menu key) any stored row → sheet titled with the label, "Now {value} · default {value}", the why text if any, and "Reset to default · Back to {default}" (disabled "Already the default"). Snackbar "{label} reset to {default} · Undo".
- Per page: overflow › "Reset this page" (lists the changed settings by name).
- Everywhere: root link "{n} settings changed from default" → **Changed settings** page: each row shows its path, label, "Now 4 per row · default 3 per row" and a Reset button; "Reset all {n}" at the bottom (confirm: "{n} changed settings go back to how Gallery set them up. Photos, folders, people, providers and your reference stay."). Reset all is also in About.
- Not counted as "changed": personal data and consent (connected folders, excluded folders, This is me, face grouping consent, providers, reference photos, pinned ratios). Resetting settings never deletes data.

### 3.4 Destructive confirmations

`LumaDialog`: 44dp error-tint icon well, serif headline that is the question with the object and count ("Delete 38 items permanently?"), one or two sentences of consequence (what goes, what stays, whether it can be undone), optional checkbox for a second, separable consequence (off by default), Cancel (outline, gets initial focus) and a confirm button that repeats the verb ("Delete permanently", "Remove reference", "Delete face data"). Reversible removals skip the dialog and use a 6s Undo snackbar (scaled by the accessibility timeout); permanent ones always use the dialog and never offer Undo they can't honour.

### 3.5 Async rows

| Case | Resting | In progress | Done | Failed |
|---|---|---|---|---|
| Test connection | "Last checked {time}. Never generates an image." | Check sequence step by step (§2.6), row not re-tappable | Status line + "Last checked Just now" | Failing step explains and stops; button "Try again" |
| Measuring storage | n/a | Skeleton in each size slot, actions disabled, title "Measuring…" | Values cross-fade in place | "Couldn't measure. Try again" in the title slot with a text button |
| Clearing a cache | Size + action | Action "Clearing…" (disabled) | Size updates, snackbar "Cleared {size}" | Snackbar "Couldn't clear thumbnails. Try again" |
| Model download | "Download models · Wi-Fi only" | Trailing `LumaProgressRing` 24dp that is also Cancel | Size shown in Models | "Waiting for Wi-Fi" / "Download failed. Try again" |
| Collector export | "Sending every 6 hours to {host}" | n/a (background) | "Last sent {time}" | "Last send failed {time}. Retrying." |

## 4. Components

New components are flagged. Everything else exists in `:core:designsystem`.

| Component | Status | Built from | Used for |
|---|---|---|---|
| `LumaSettingRow` | **New** | `LumaListRow`, `LumaSwitch` | Every setting row (§3.1): change dot, value subtitle, long-press reset |
| `LumaSettingsSearch` | **New** | `LumaSearchField`, `LumaListRow` | Root search with highlighted matches and inline switches |
| `LumaThemePicker` | **New** | `LumaRadioCard` semantics | Appearance › Theme |
| `LumaGridDensityPicker` | **New** | `LumaSegmentedControl` | Appearance › Photos per row |
| `LumaBatteryThreshold` | **New** | Canvas + `LumaHaptics` | Photo understanding › On battery |
| `LumaReadinessHeader` | **New** | `LumaProgressRing` | AI & search header |
| `LumaMoreSection` | **New** | — | Collapsed "Fine-tuning" sections |
| `LumaRouteSummary` | **New** | `LumaListRow` | Image generation › Where previews are made |
| `LumaReorderList` | **New** | `LumaListRow` | Providers order |
| `LumaSpendSentence` | **New** | `LumaLinkButton`, `LumaLinearProgress` | Spending sentence + meter |
| `LumaMoneySheet` | **New** | `LumaBottomSheet`, `LumaNumberField`, `LumaFilterChip` | Threshold and limits |
| `LumaCheckSequence` | **New** | — | Test connection (providers, collector) |
| `LumaReferenceSlots` | **New** | `LumaImage` | Reference photo slots (spec screen 23) |
| `LumaPromiseHeader` | **New** | — | Privacy & data header |
| `LumaRemovableRow` | **New** | `LumaListRow`, `LumaIconButton` | Connected/excluded folders |
| `LumaReturnPill` | **New** | `LumaSurface` | Deep-link "Back to {caller}" |
| `LumaBottomSheet`, `LumaDialog`, `LumaSnackbar`, `LumaSegmentedControl`, `LumaSwitch`, `LumaRadio`, `LumaTextField`, `LumaSkeletonLine`, `LumaStatePanel`, `LumaTopAppBar`, `LumaIconWell`, `LumaFilterChip` | Existing | | Sheets, confirms, Undo, controls, empty states |

## 5. States (per surface)

| Surface | Resting | Pressed / focus / hover | Loading | Partial | Empty | Unavailable | Failed | Undo / restored |
|---|---|---|---|---|---|---|---|---|
| Root | Status sentence + rooms | Row wash / ring | n/a (all local) | "312 more today" | n/a | "Photo understanding is off." | n/a | Snackbar from any reset |
| Search | Field | — | n/a (sync, in-memory) | — | "No setting matches…" + chips | Labs items hidden until on | — | Inline switch toggles in place |
| Photo understanding | Battery control live | Knob scale 1.12 while dragging | — | "312 left" | "Every photo is understood." | Disabled control when charging-only | Thermal pause stated in the header line | Notification change has Undo |
| Providers | Ordered list | Lift on drag (scale 1.02, shadow) | Checks running | One offline provider | "Add a provider to make previews online." | This phone: "Can't make previews (needs 12 GB of memory)" | Key rejected (diamond dot + inline error) | Remove has Undo |
| Reference photo | Slots | — | Picker returning | Full body missing | Empty state only | Key/file lost: "Reference unavailable. Add it again." | — | Remove has Undo; file purged after |
| Storage | Sizes + bar | — | Skeleton slots | — | Trash empty: no Empty button | — | "Couldn't measure" | Clears are not undoable and say so by being immediate and safe |
| Collector | Off | — | Checks | "Not tested yet" | Off | — | "The collector refused it" | Remove confirmed |

## 6. Motion and haptics

- Page push/pop: translateX 40dp + fade, 240ms, standard easing; reduced motion: 120ms fade only. Sheets: 240ms in (emphasized decelerate), 200ms out. Dialog: scale 0.96 → 1 + fade, 200ms.
- Highlight on deep link: wash opacity 2600ms; ring opacity/scale (0.98 → 1); reduced motion: static wash at 0.7 and ring for 3.2s.
- Switch: thumb translateX + scale 0.667 → 1 (16 → 24dp) and fill opacity, 180ms; TOGGLE_ON/OFF haptics.
- Segmented thumb: translateX 180ms. Battery handle and fill: translateX 120ms; detent haptic SEGMENT_TICK; 140ms knob pulse.
- Storage values: opacity cross-fade 240ms. Skeleton shimmer: translateX 1400ms linear, off under reduced motion.
- Nothing animates width, height, colour or layout. App-bar hairline fades (opacity), it doesn't grow.
- Haptics follow `appearance.haptics` and the system setting; with haptics off, every change still has a visual and spoken confirmation.

## 7. Accessibility

- **TalkBack order (root):** title → search field → status sentence (one node, `liveRegion = Polite`) → action links → rooms in order (each: "{room}, {summary}, changed from default" when applicable) → About → version.
- **Child page:** back ("Back" or "Back to {caller}") → title → breadcrumb → lead → for each section: section heading (`heading()`) → rows → footnote → return pill last.
- Switch rows: one node, role Switch, label + subtitle, state on/off; disabled rows announce the reason. Segmented: radio group with "{option}, {n} of {m}". Battery: slider semantics (§2.3). Reorder: custom actions Move up / Move down. Check sequence: `liveRegion = Polite`, each finished step announced once.
- Targets ≥ 48dp everywhere (value chips in the spend sentence get 48dp hit boxes around 17sp text).
- Font scale 1.3–2.0: rows grow; trailing values move under the label above 1.5× (`FlowRow` fallback); the battery control keeps its 64dp body and moves the tick captions to two rows; the three theme tiles become a 2 + 1 grid above 1.6×; the status sentence wraps freely. Tested target: 2.0× at 412dp width without truncating labels.
- Colour is never the only signal: change dot has a spoken label; provider status uses dot shape + text; check steps use glyph + text; hatch vs fill in the battery; search highlight is underlined.
- Contrast: secondary text is never placed on sand (muted on sand fails AA, design-tokens §2); note blocks use content colour on sand.
- Reduced motion: §6. Keyboard: Tab order follows TalkBack order; Enter/Space activate; Esc closes sheets, then goes back.

## 8. Copy

Exact strings are in `registry.js` (labels, subtitles, options, explanations) and in this document (§1–§3). Templates used by live summaries:

| Where | Template |
|---|---|
| Root › Appearance | `{theme} · {n} per row` |
| Root › Library | `{sources} sources · trash keeps {days} days` |
| Root › Editing & sharing | `Keeps originals · {removes\|keeps} location when sharing` |
| Root › AI & search | `Search ready · {done} photos indexed` / `Photo understanding is off` |
| Root › Wardrobe | `{first provider} · {spent} of {limit} this month` / `Previews off` |
| Root › Privacy & data | `Diagnostics stay on this phone · {size}` / `Diagnostics also go to your collector` / `Diagnostics off` |
| Status sentence | `Search is ready. {done} photos understood, {left} more today.` / `…; {left} wait for a charger.` / `Every photo is understood.` / `Photo understanding is off. Search finds dates, places and folders.` |
| Battery sentence | `Keeps going until {n}%, then waits for a charger.` / `The first pass waits for a charger. After that, keeps going until {n}%.` (first index not finished) / `Waits for a charger. Turn off Only while charging to use the battery too.` |
| Battery estimate | `Now {b}%. The last {left} photos finish in about {t}.` / `Now {b}%, below {n}%. {left} photos wait for a charger.` / `Charging now, so it's working. {left} photos left, about {t}.` |
| Spend | `Ask me before a preview costs more than {x}.` · `Stop for the month at {y}.` · `{spent} spent this month · resets {date} · counted on this phone` |
| Return pill | `Back to {caller}` |
| Changed link | `{n} setting(s) changed from default` |

Numbers use the locale's grouping and tabular figures. Money keeps two decimals. Dates follow the gallery's "24 Aug 2026" format.

## 9. Settings inventory

89 stored settings: 79 global (4 of them in hidden Labs) and 10 per provider, 27 actions, 16 navigation rows: 141 registry entries in total. Generated from `registry.js`; "Where" is the page path, "‹Provider›" is each provider's detail page.

<!-- INVENTORY:START (generated: node design/explorations/settings/inventory.js) -->
| Key | Label | Where | Control | Default | Options | Deep-linked from | Component |
|---|---|---|---|---|---|---|---|
| `appearance.theme` | Theme | Appearance | Segmented | Match Android | Match Android / Light / Dark |  | `LumaThemePicker` (new) |
| `appearance.viewer_bg` | Viewer background | Appearance | Sheet (radio) | Always dark | Always dark / Match theme |  |  |
| `appearance.header_light` | Soft light in headers | Appearance | Switch | On |  |  |  |
| `appearance.grid_columns` | Photos per row | Appearance | Grid density | 3 per row | 3 per row / 4 per row / 5 per row / 7 per row | All > View options > Photos per row | `LumaGridDensityPicker` (new) |
| `appearance.thumb_shape` | Thumbnail shape | Appearance | Segmented | Square | Square / Whole photo | All > View options |  |
| `appearance.places_with_dates` | Places next to dates | Appearance | Switch | On |  |  |  |
| `appearance.motion` | Motion | Appearance | Sheet (radio) | Match Android | Match Android / Less motion |  |  |
| `appearance.haptics` | Haptics | Appearance | Switch | On |  |  |  |
| `appearance.date_snap` | Gentle date snapping | Appearance | Switch | On |  | All > date rail (long-press the date pill) |  |
| `library.photo_access` | Photo access | Library | Opens Android | — |  | Sources and recovery > Manage access |  |
| `library.show_nomedia` | Show folders hidden by .nomedia | Library | Switch | Off |  |  |  |
| `library.sort` | Sort All by | Library | Sheet (radio) | Date taken | Date taken / Date added / Date modified | All > View options > Sort |  |
| `library.new_items` | New photos while you browse | Library | Sheet (radio) | Wait for me | Wait for me / Add them right away |  |  |
| `library.bursts` | Bursts | Library | Sheet (radio) | Stack them | Stack them / Show every shot |  |  |
| `library.screenshots` | Screenshots in All | Library | Switch | On |  |  |  |
| `library.folder_sort` | Sort folders by | Library | Sheet (radio) | Recently updated | Recently updated / Name / Number of photos / Size | Folders > Options |  |
| `library.folder_layout` | Folder layout | Library | Segmented | Flat | Flat / Nested | Folders > Options |  |
| `library.trash_days` | Keep deleted items for | Library | Sheet (radio) | 30 days | 7 days / 15 days / 30 days / 60 days | Trash > Options |  |
| `library.trash_confirm` | Ask before moving to trash | Library | Switch | Off |  |  |  |
| `library.trash_open` | Open Trash | Library | Action | — |  |  |  |
| `library.include_sd` | SD card | Library › Sources | Switch | On |  |  |  |
| `library.connected_folders` | Connected folders | Library › Sources | List | None |  |  | `LumaRemovableRow` (new) |
| `library.add_folder` | Connect a folder | Library › Sources | Action | — |  |  |  |
| `library.recovery` | Sources and recovery | Library › Sources | Action | — |  |  |  |
| `library.excluded_list` | Excluded folders | Library › Excluded folders | List | None |  |  |  |
| `edit.done` | When you tap Done | Editing & sharing | Sheet (radio) | Keep the original | Keep the original / Keep the original and save a copy | Editor > Done (long-press) |  |
| `edit.export_format` | Format | Editing & sharing | Sheet (radio) | Same as the original | Same as the original / JPEG / HEIF / PNG | Editor > Export copy > Format |  |
| `edit.export_quality` | Quality | Editing & sharing | Sheet (radio) | High | High / Standard / Smaller |  |  |
| `edit.export_details` | Keep photo details | Editing & sharing | Switch | On |  |  |  |
| `edit.export_location` | Keep location | Editing & sharing | Switch | On |  |  |  |
| `edit.export_folder` | Save copies to | Editing & sharing | Sheet (radio) | Next to the original | Next to the original / Pictures > Gallery |  |  |
| `edit.straighten_snap` | Pause at 0° when straightening | Editing & sharing | Switch | On |  |  |  |
| `edit.crop_grid` | Grid lines | Editing & sharing | Sheet (radio) | While adjusting | While adjusting / Always / Never |  |  |
| `edit.suggest_frame` | Suggest frame | Editing & sharing | Switch | On |  |  |  |
| `edit.pinned_ratios` | Pinned ratios | Editing & sharing | List | None |  | Crop > More > Pin |  |
| `share.remove_location` | Remove location when sharing | Editing & sharing | Switch | On |  | Share safely (screen 11) |  |
| `share.camera_details` | Remove camera details when sharing | Editing & sharing | Switch | Off |  |  |  |
| `share.suggest_hide_faces` | Suggest faces to hide | Editing & sharing | Switch | On |  |  |  |
| `share.size` | Share size | Editing & sharing | Sheet (radio) | Original | Original / Large · 2048 px / Medium · 1280 px | Share safely > More options |  |
| `ai.understand_enabled` | Understand my photos | AI & search › Photo understanding | Switch | On |  |  |  |
| `ai.keep_going_away` | Keep going after you leave Gallery | AI & search › Photo understanding | Switch | On |  |  |  |
| `ai.charging_only` | Only while charging | AI & search › Photo understanding | Switch | Off |  | Indexing notification > Only while charging |  |
| `ai.battery_floor` | On battery, keep going above | AI & search › Photo understanding | Battery threshold | Above 50% | Above 20% / Above 30% / Above 40% / Above 50% / Above 60% / Above 70% / Above 80% / Above 90% | Search > coverage > Paused; Indexing notification | `LumaBatteryThreshold` (new) |
| `ai.finish_now` | Finish now while charging | AI & search › Photo understanding | Action | — |  |  |  |
| `ai.read_text` | Read text in photos | AI & search | Switch | On |  |  |  |
| `ai.text_languages` | Text languages | AI & search | Sheet (radio) | Same as your phone | Same as your phone / Latin scripts only |  |  |
| `ai.object_actions` | Things you touch in the viewer | AI & search | Switch | On |  |  |  |
| `ai.faces` | Group faces | AI & search › People & faces | Switch | Off |  | People (first open); Reference picker > suggestions |  |
| `ai.this_is_me` | This is me | AI & search › People & faces | Sheet (radio) | Not chosen | Not chosen / Asha / Rohan / Meera |  |  |
| `ai.hidden_people` | Hidden people | AI & search › People & faces | List | None |  |  |  |
| `ai.delete_faces` | Delete face data | AI & search › People & faces | Destructive action | — |  |  |  |
| `ai.anticipate` | Anticipate actions | AI & search | Switch | On |  |  |  |
| `ai.prov_marker` | Mark AI images in the grid | AI & search › AI info | Sheet (radio) | When it's certain | When it's certain / Also when labelled / Never | Viewer > Details > AI info |  |
| `ai.prov_credentials` | Check Content Credentials | AI & search › AI info | Switch | On |  |  |  |
| `ai.prov_estimates` | Estimate when there are no credentials | AI & search › AI info | Switch | Off |  |  |  |
| `ai.precision` | Search precision | AI & search | Sheet (radio) | Standard | Standard / High |  |  |
| `ai.model_downloads` | Download models | AI & search | Segmented | Wi-Fi only | Wi-Fi only / Any network | Model download prompt > Change |  |
| `wardrobe.person` | Whose wardrobe | Wardrobe | Sheet (radio) | Not set | Asha / Rohan / Chosen photos only |  |  |
| `wardrobe.scan_new` | Look for clothes in new photos | Wardrobe | Switch | On |  |  |  |
| `gen.enabled` | AI previews | Wardrobe › Image generation | Switch | On |  |  |  |
| `gen.prefer_remote` | Prefer an online provider over this phone | Wardrobe › Image generation | Switch | Off |  |  |  |
| `gen.providers` | Providers | Wardrobe › Image generation | List | None |  |  | `LumaReorderList` (new) |
| `gen.add_provider` | Add provider | Wardrobe › Image generation | Action | — |  |  |  |
| `gen.ask_above` | Ask before a preview costs more than | Wardrobe › Image generation | Money sheet | $0.25 | $0.10 / $0.25 / $0.50 / $1.00 | Cost confirm card > Change limit |  |
| `gen.monthly_cap` | Monthly limit | Wardrobe › Image generation | Money sheet | No limit | No limit / $2.00 / $5.00 / $10.00 / $20.00 | First-use offer; Cost confirm card > Change limit |  |
| `gen.switch_auto` | Switch automatically when a provider fails | Wardrobe › Image generation | Switch | Off |  |  |  |
| `gen.queue_network` | Send queued previews | Wardrobe › Image generation | Segmented | Wi-Fi only | Wi-Fi only / Any network | Queued preview chip > Change; Queued preview notification > Network settings |  |
| `gen.notify_ready` | Tell me when a preview is ready | Wardrobe › Image generation | Switch | On |  |  |  |
| `gen.disclosure` | What gets uploaded | Wardrobe › Image generation | Action | — |  |  |  |
| `gen.upload_size` | Upload size | Wardrobe › Image generation | Sheet (radio) | Standard · 1024 px | Standard · 1024 px / Detailed · 1536 px |  |  |
| `gen.keys_unlock` | Require screen unlock to use keys | Wardrobe › Image generation | Switch | Off |  |  |  |
| `provider.name` | Name | Wardrobe › Image generation › ‹Provider› | Text field | (format name) |  |  |  |
| `provider.base_url` | Address | Wardrobe › Image generation › ‹Provider› | Text field | (preset for OpenAI, OpenRouter, Gemini; blank for custom) |  |  |  |
| `provider.api_key` | API key | Wardrobe › Image generation › ‹Provider› | Secret field | Empty |  | Generation choice > Key rejected > Open provider settings |  |
| `provider.model` | Model | Wardrobe › Image generation › ‹Provider› | Sheet (radio) | (provider's recommended) |  |  |  |
| `provider.test` | Test connection | Wardrobe › Image generation › ‹Provider› | Action | — |  |  | `LumaCheckSequence` (new) |
| `provider.enabled` | Use this provider | Wardrobe › Image generation › ‹Provider› | Switch | On |  |  |  |
| `provider.monthly_cap` | Limit for this provider | Wardrobe › Image generation › ‹Provider› | Money sheet | No limit |  |  |  |
| `provider.cleartext_ok` | Unencrypted server on my network | Wardrobe › Image generation › ‹Provider› | Switch | Off |  |  |  |
| `provider.trust_ca` | Trust my own certificate | Wardrobe › Image generation › ‹Provider› | Switch | Off |  |  |  |
| `provider.edits` | Server edits images | Wardrobe › Image generation › ‹Provider› | Switch | Off |  |  |  |
| `provider.several` | Server accepts several images | Wardrobe › Image generation › ‹Provider› | Switch | Off |  |  |  |
| `provider.remove` | Remove provider | Wardrobe › Image generation › ‹Provider› | Destructive action | — |  |  |  |
| `reference.slots` | Reference photos | Wardrobe › Reference photo | List | None |  |  | `LumaReferenceSlots` (new) |
| `reference.include_default` | Include in previews by default | Wardrobe › Reference photo | Switch | On |  | Reference sheet > Manage in settings |  |
| `reference.update_after` | Suggest updating after | Wardrobe › Reference photo | Sheet (radio) | 12 months | Never / 6 months / 12 months / 24 months |  |  |
| `reference.uploaded` | What gets uploaded | Wardrobe › Reference photo | Action | — |  |  |  |
| `reference.remove` | Remove reference | Wardrobe › Reference photo | Destructive action | — |  |  |  |
| `reference.delete_previews` | Also delete previews made on you | Wardrobe › Reference photo | Switch | Off |  |  |  |
| `privacy.diagnostics` | Diagnostics data | Privacy & data | Segmented | Full | Off / Basic / Full | Diagnostics > Level |  |
| `privacy.export_file` | Export diagnostics file | Privacy & data | Action | — |  |  |  |
| `privacy.delete_diagnostics` | Delete diagnostics data | Privacy & data | Destructive action | — |  |  |  |
| `privacy.search_history` | Remember recent searches | Privacy & data | Switch | On |  |  |  |
| `privacy.clear_searches` | Clear recent searches | Privacy & data | Action | — |  |  |  |
| `collector.endpoint` | Collector address | Privacy & data › Your own collector | Text field | Empty |  |  |  |
| `collector.headers` | Headers | Privacy & data › Your own collector | Secret field | Empty |  |  |  |
| `collector.test` | Test connection | Privacy & data › Your own collector | Action | — |  |  | `LumaCheckSequence` |
| `collector.network` | Send | Privacy & data › Your own collector | Segmented | Wi-Fi only | Wi-Fi only / Any network |  |  |
| `collector.device_model` | Include phone model | Privacy & data › Your own collector | Switch | Off |  |  |  |
| `collector.reset_id` | Reset install ID | Privacy & data › Your own collector | Action | — |  |  |  |
| `collector.remove` | Stop sending and remove | Privacy & data › Your own collector | Destructive action | — |  |  |  |
| `storage.thumb_cap` | Thumbnail space | Privacy & data › Storage & cache | Sheet (radio) | Automatic | Automatic / 256 MB / 512 MB / 1 GB |  |  |
| `storage.preview_cap` | Space for unsaved previews | Privacy & data › Storage & cache | Sheet (radio) | 500 MB | 250 MB / 500 MB / 1 GB |  |  |
| `storage.clear_thumbs` | Clear thumbnails | Privacy & data › Storage & cache | Action | — |  |  |  |
| `storage.clear_previews` | Clear unsaved previews | Privacy & data › Storage & cache | Action | — |  |  |  |
| `storage.rebuild_index` | Rebuild search index | Privacy & data › Storage & cache | Action | — |  |  |  |
| `storage.remove_models` | Remove downloaded models | Privacy & data › Storage & cache | Destructive action | — |  |  |  |
| `storage.empty_trash` | Empty trash | Privacy & data › Storage & cache | Destructive action | — |  |  |  |
| `about.version` | Version | About Gallery | Action | — |  |  |  |
| `about.reset_all` | Reset all settings | About Gallery | Destructive action | — |  |  |  |
| `labs.diagnostics` | Diagnostics | About Gallery › Labs | Action | — |  |  |  |
| `labs.debug_level` | Debug diagnostics | About Gallery › Labs | Switch | Off |  |  |  |
| `labs.ml_overlay` | AI activity overlay | About Gallery › Labs | Switch | Off |  |  |  |
| `labs.single_process` | Run AI inside the app process | About Gallery › Labs | Switch | Off |  |  |  |
| `labs.local_generation` | Try on-device generation | About Gallery › Labs | Switch | Off |  |  |  |
| `labs.hide` | Hide Labs | About Gallery › Labs | Action | — |  |  |  |
<!-- INVENTORY:END -->

## 10. Defaults I think are wrong, and contradictions found

1. **Background indexing on battery (`ai.battery_floor` = 50%). Decided.** The first full index waits for a charger. After it completes, top-up and incremental indexing may run on battery at or above the threshold (default 50%). The battery sentence says so ("The first pass waits for a charger. After that, keeps going until 50%."). Background indexing posts no notification; only Finish now does (ml-runtime §4.4, §15 D2).
2. **Monthly limit (`gen.monthly_cap` = none until accepted). Decided.** The first-use offer pre-selects $5.00 so accepting is one tap, and the person can change or decline it. It is never silently on.
3. **"Full" as the default diagnostics level.** D14's reasoning holds (local-only, cheap), but the word "Full" on a privacy page reads like "share everything". Keep Full, and the subtitle must always carry "Stays on this phone"; consider renaming the visible labels to Off / Essential / Detailed while keeping the stored enum.
4. **A "Full motion" override.** Not offered. Overriding Android's Remove animations harms people who need it. Motion is Match Android / Less motion only.
5. **Search precision as a visible setting.** D4 says it only needs to exist if 256-D misses the 97% recall gate. Nobody can make that choice well; it sits behind Fine-tuning and should be removed entirely if the gate passes.
6. **Include the reference by default (`reference.include_default` = on).** Per spec. It is acceptable only because the first inclusion per provider reopens the disclosure and the chip shows the state on every request; if either of those slips, the default must become off.
7. **Trash retention.** Internal storage uses Android's MediaStore trash, which keeps items about 30 days and isn't app-controllable; `library.trash_days` can only govern Gallery's own trash for SD cards and connected folders. The subtitle says so. Verify the MediaStore expiry behaviour on Android 14–16 before shipping the setting.
8. **Upload set. Decided.** Generation uploads item cutouts, plus the user's reference photo only when it is included for that request. Original library photos are never uploaded (generation-providers §3.4, DG4, DG10).
9. **Contradiction:** telemetry §10 places the level at "Settings → Privacy"; this spec names the room "Privacy & data". Same place, longer name; update the reference when convenient.

## 11. Edge cases

- Phone not eligible for on-device generation: "Prefer online" forced on and disabled with the reason; This phone row disabled and last; no provider at all → Where line reads "Add a provider to make previews online." and Generate in screen 19 points here.
- All providers off: Where line "No provider is on. Turn one on or add one."
- Arriving by deep link to a setting that is hidden by a master switch (e.g. queue network while AI previews are off): the master row is highlighted instead, with the target named in its subtitle for that visit ("Turn on AI previews to change Send queued previews").
- Deep link to a removed provider: lands on Image generation with snackbar "That provider was removed."
- Font scale 2.0 with the battery control: tick captions wrap to two rows; the knob value hides (the sentence carries it).
- Labs: version tapped 3–6 times shows "{n} more taps to open Labs"; at 7 "Labs is on. You'll find it below."; Labs › Hide Labs removes it again. Debug diagnostics reverts to Full after 30 minutes or restart.
- Reset all while a test or measurement is running: the async work continues; only values reset.
- Process death on a settings page: values are already persisted (DataStore writes on change; the battery commits on drag end); the page restores scroll by key.

## 12. Performance contract (Compose)

Settings must never redo work for a value that only affects one element. The prototype follows the same rules (one build per navigation; a single coalesced `refresh()` that writes only changed leaves; search filters pre-built rows; async rows update in place; transform/opacity motion only), and was audited with a MutationObserver (§13).

**Data.**
- `SettingsStore` wraps one Proto DataStore. It exposes `fun <T> observe(key: SettingKey<T>): StateFlow<T>` per key (`map { it.field }.distinctUntilChanged().stateIn(...)`), plus `isChanged(key): StateFlow<Boolean>`. Writes go through `suspend fun set(key, value)` on `Dispatchers.IO`.
- `SettingDescriptor` (key, label, type, options, default, synonyms, page) is `@Immutable`, generated once from the same table as this spec; lists are `ImmutableList` (`kotlinx-collections-immutable`, already in the catalog).

**Leaf composables.**
- Each `LumaSettingRow` collects only its own key: toggling "Haptics" recomposes one row, not the page or the list. The page composable takes descriptors and keys only, never values.
- Subtitles that depend on a value are derived in the row: `val sub by remember(key) { store.observe(key).map(descriptor::subtitle) }.collectAsStateWithLifecycle(initial)`.
- The change dot reads `isChanged(key)` and draws in `drawBehind { if (changed) drawCircle(...) }`, so a change flips only the draw phase.
- Root summaries are one leaf `Text` per room, each fed by its own `Flow<String>`; the status sentence is two `Text`s fed by an indexing-progress flow sampled to 4 Hz (`.sample(250.milliseconds)`) and rounded to coarse steps (whole photos, and minutes for estimates) so it never re-lays-out per photo.
- The readiness ring reads progress in `drawWithCache`/`onDrawBehind` from a `State<Float>`: no recomposition per update.

**Lists and search.**
- Every page is a `LazyColumn` with `items(rows, key = { it.key.id }, contentType = { it.type })`. Section headers have their own `contentType`.
- Search: the index (lowercased label, synonyms, options, path) is built once on `Dispatchers.Default` into an immutable structure. `snapshotFlow { queryState.text }` → `conflate()` → `mapLatest { index.rank(it) }` on Default → `ImmutableList<Result>` with stable keys equal to the setting key, so the `LazyColumn` diffs instead of rebuilding. Match highlights are precomputed `AnnotatedString`s in the result model. Inline switches in results observe the same per-key flows as their rows.

**Controls.**
- `LumaBatteryThreshold`: drag state is a `MutableFloatState` local to the control; the knob and fill move with `Modifier.graphicsLayer { translationX = ... }` (draw-phase read). The detent value is `derivedStateOf { (raw / 10).roundToInt() * 10 }`; only a detent change recomposes the sentence and fires the haptic. The value is written to the store on drag end, not per move. Bounds are measured once per gesture in `onSizeChanged`, not per pointer event.
- Switches, segmented thumbs, sheets and the highlight animate via `animateFloatAsState` read inside `graphicsLayer`/`drawBehind`.
- Provider reorder uses `Modifier.animateItem()` with stable keys; the dragged row offset is a `graphicsLayer` translation.

**Async rows.**
- `CheckSequenceState` holds a fixed-size `SnapshotStateList<StepState>`; each step row reads only its own element, so step 3 finishing doesn't recompose steps 1, 2 and 4. Icons swap by alpha, not `AnimatedContent`.
- Storage sizes come from one `StateFlow<StorageSizes>` computed on IO; each `StorageRow` selects its field with `map { it[category] }.distinctUntilChanged()`. Value slots have a fixed min width (`Modifier.widthIn(min = 56.dp)`) and `fontFeatureSettings = "tnum"`; the skeleton → value change is an alpha cross-fade in the same slot, so there is no layout shift.

**Main thread.** No DataStore, file-size walking, DB, JSON or network work on Main; storage measuring, test connection and search ranking all run on IO/Default and post immutable results.

**Verify.** Layout Inspector recomposition counts while (a) toggling a switch, (b) dragging the battery control, (c) typing a 10-character query, (d) running Test connection, (e) opening Storage & cache: only the affected leaves may recompose. Add a Macrobenchmark journey "open Settings → search 'battery' → drag threshold" with frame metrics on the benchmark build (Pixel 9).

## 13. Prototype self-audit (performance rules)

Checked in the prototype (Chrome, MutationObserver on the phone viewport, after the screen was built):

| Check | Result |
|---|---|
| Toggle a switch, change two segmented controls on Appearance | 0 element insertions/removals; 12 attribute writes, 1 text write |
| Type "batt" then "battery" in search | 0 container rebuilds; rows toggled with `hidden` and CSS `order` (stable keys); highlight via the CSS Custom Highlight API; only the result-count text node written |
| Storage & cache measuring → measured | 0 element insertions/removals; skeletons hidden, values revealed, bar segment `flex-grow` set once |
| Test connection (add sheet and provider page) | Step rows pre-rendered; icon class, `textContent` and `hidden` updates only (a step's optional link is created once on first reveal) |
| Battery drag | Handle and fill move by `transform`; text updates only on 10% detents; bounds measured once per gesture; pointer moves coalesced per frame |
| Provider reorder | Existing nodes moved with `appendChild`; drag offset written once per frame via `transform` |
| CSS transitions/animations | All are `transform` or `opacity` (switch, segmented thumb, sheets, dialog, snackbar, press wash, highlight, shimmer, meter, battery, app-bar hairline); no width/height/left/colour transitions remain |
| Numbers | `font-variant-numeric: tabular-nums` on every live figure; fixed-width size slots |
| Throttling | All updates coalesced to one pass per frame (`requestAnimationFrame`, with a 16ms timer fallback when the tab is hidden); no timers drive text |
| Accepted exceptions | Navigating to a page builds that page once (a route change); opening a sheet builds the sheet once; theme change repaints the app (intended) |
