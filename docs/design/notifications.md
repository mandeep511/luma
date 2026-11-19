# Notifications

Status: design spec, 9 October 2026. Prototype: `design/explorations/notifications/index.html` (status bar, shade, lock screen and channel settings; light and dark system themes; every state below is clickable; "Play progress" runs the live simulation at the real one-update-per-second throttle).
Reads with: `docs/architecture/ml-runtime.md` §4.4–4.5 and D2, `docs/architecture/generation-providers.md` §2.7 and §4.2, `docs/research/folders-organization.md` (durable operations, trash), `docs/spec.md` §18 Sources.

Platform facts are tagged as in the research docs: **[K]** background knowledge of the Android 16 (API 36) SDK not re-checked against the API reference today, **[?]** uncertain. Every [K]/[?] row must be verified against the current API reference before code depends on it. Android 17 (API 37): no notification API change is assumed by this spec **[?]**; re-check its behaviour-changes page before building.

## 1. Voice and principles

1. **Silent by default.** No Gallery channel makes a sound or vibrates, and none uses heads-up. Users can raise a channel themselves; Gallery never asks them to.
2. **Earn the slot.** Gallery posts only for work the user started or agreed to, results they are waiting for, and problems only they can fix. Incremental indexing of new captures, small moves that finish while the app is open, and routine source changes never post (the app shows them in place).
3. **One subject, one sentence.** Title says what is happening to what ("Moving 480 photos to Goa 2026"). Text says the number, the cost or the reason ("212 of 480, about 2 min left"). No "successfully", no exclamation marks, no emoji, no "Oops".
4. **Every notification is one tap from its control.** Tap opens the exact screen (deep link §7). The action row offers the one or two verbs that change the outcome: Pause, Stop, Undo, Retry, Network settings.
5. **Honest about cost and privacy.** Network notifications say what is sent and where ("Sends 3 item cutouts to OpenRouter"), downloads say the size and network, and the lock screen never shows photos.
6. **Never destructive from the shade.** No "Delete", "Empty trash" or "Move to trash" actions. Restore and Undo are allowed because they are safe and reversible.
7. **Clean up after itself.** Results time out (`setTimeoutAfter`) when they stop being useful: Undo-bearing notifications when Undo expires, finished results after 4–24 h. Opening the relevant screen in the app cancels the matching notification.

Gallery can't style the shade. Notifications render in the system font and system colours. Gallery's identity comes through the monochrome small icon (LumaIcons glyphs on a 24 dp grid), `setColor` bronze (`#7A542E`; the system lightens it for dark shades), thumbnails where useful, and above all the copy. No custom `RemoteViews` (they break Live Updates, theming and accessibility).

## 2. Channels

Created at first launch. IDs are stable forever (renaming a channel's display name is fine; changing an ID orphans the user's settings).

| Group | Channel ID | Name (user-visible) | Description (user-visible) | Importance | Sound / vibration | Badge | Lock-screen visibility |
|---|---|---|---|---|---|---|---|
| Work in progress | `understanding` | Photo understanding | Progress while Gallery learns what's in your photos | LOW | none | no | PRIVATE |
| Work in progress | `downloads` | Model downloads | Downloads you start, like the search pack | LOW | none | no | PRIVATE |
| Work in progress | `files` | Moves, copies and exports | Progress and results for file work you start | LOW | none | no | PRIVATE |
| Work in progress | `previews_progress` | Previews in progress | Previews that are queued or being created | LOW | none | no | PRIVATE |
| Results and problems | `previews_ready` | Finished previews | When a preview you asked for is ready | DEFAULT | none (`setSound(null, null)`, vibration off) | yes | PRIVATE |
| Results and problems | `attention` | Needs your attention | Problems only you can fix, like no space or a failed preview | DEFAULT | none | yes | PRIVATE |
| Reminders | `trash` | Trash reminders | Before photos in Trash are deleted for good | LOW | none | no | PRIVATE |
| Reminders | `storage` | Storage and access | When an SD card or photo access change affects running work | LOW | none | no | PRIVATE |

- LOW channels land in the shade's **Silent** section, show no status-bar icon (system default) and never interrupt. DEFAULT channels sit in the main **Notifications** section and show a status-bar icon, still with no sound.
- No channel is HIGH or MIN. MIN would hide the foreground-service notification the user needs for Pause; HIGH would peek.
- If promotion to a Live Update requires a channel above LOW **[?]**, add `live_progress` ("Live progress", DEFAULT, no sound) and post promoted progress there; everything else stays as above.
- Channel groups (`NotificationChannelGroup`): `work` "Work in progress", `results` "Results and problems", `reminders` "Reminders".
- In-app: Settings › Notifications mirrors these eight with plain switches and a "System settings" link (`Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS` with the channel ID). Toggling a channel in-app opens the system screen; Gallery doesn't fake a parallel state.

### Permission (`POST_NOTIFICATIONS`, Android 13+)

Never at first launch. Ask in context, once, the first time the user starts something that may outlive the screen: enabling "Understand my photos", "Finish now" on understanding, a model download, a queued preview, or a move of more than 200 items. Pre-prompt sheet (LumaBottomSheet):

> **Show progress while you're away?**
> Gallery can show a quiet notification while this runs, with Pause and Stop. It never makes a sound.
> [Not now] [Continue]

"Continue" shows the system dialog. If denied, the work still runs; progress lives in the app (Explore › Index, Recent file activity, the outfit chip), and Gallery doesn't ask again for 90 days or until the user opens Settings › Notifications. Foreground-service notifications are still shown by the system in its task manager **[K]**.

## 3. Platform behaviour

| Topic | Rule |
|---|---|
| Progress style | API 36+: `Notification.ProgressStyle` with `setProgress`, `setProgressSegments`, `setProgressPoints`, `setProgressTrackerIcon` **[K]**. Below 36: `setProgress(max, value, indeterminate)` on a standard notification, same copy. Use `setStyledByProgress(false)` so the segment colours stay bronze **[K, verify name]**. |
| Live Updates | Request promotion (`setRequestPromotedOngoing(true)` plus `POST_PROMOTED_NOTIFICATIONS`; check `NotificationManager.canPostPromotedNotifications()`) **[K, verify]** only for work that is user-started, ongoing and awaited: moves/copies/imports over 15 s, exports, and preview creation while the app is in the background. Never for understanding or model downloads (long, unattended, not time-sensitive). Status-bar chip text via `setShortCriticalText`: "44%", "5/12", "Sending" **[K]**. If promotion is refused, the same notification shows normally. |
| Foreground services | Understanding "Finish now": `mediaProcessing` FGS (API 35), started only from the foreground; during the first full index only while charging, afterwards while charging or above the user's battery threshold (ml-runtime §4.4, D2); 6 h per 24 h limit, handle `onTimeout` by stopping cleanly and posting "Continues when charging" **[K]**. File moves/copies/imports: `dataSync` FGS (6 h/day cap on API 35+) **[K]**. Exports that re-encode: `mediaProcessing`. |
| User-initiated data transfer | Model downloads and preview uploads: `JobInfo.Builder.setUserInitiated(true)` with `RUN_USER_INITIATED_JOBS`, `setNotification` within the job's start window, end policy remove **[K]**. WorkManager support for UIDT is unverified **[?]**; use JobScheduler directly if needed. |
| Dismissal | Android 14+ lets users swipe away FGS notifications **[K]**. Swiping does **not** stop the work. The service re-posts only on a state change (e.g. finished or failed), never on a timer. |
| Update rate | At most one update per second per notification, and only when the visible text or progress bucket (1%) changes. `setOnlyAlertOnce(true)` on every notification. Always reuse the same notification ID per job. |
| Grouping | Group keys `gallery.files`, `gallery.previews`. When two or more notifications share a key, post a summary (`setGroupSummary(true)`, `GROUP_ALERT_CHILDREN`): "2 file jobs finished", "2 previews ready". Ongoing progress notifications are never grouped with results. Gallery always sets a group so the system's forced auto-grouping (Android 16 **[K]**) never merges unrelated items. |
| Lock screen | Every notification is `VISIBILITY_PRIVATE` with an explicit `setPublicVersion` (titles in §5). No thumbnails, file names, folder names, outfit names, people or providers on the public version. |
| Ranking | Ongoing progress `CATEGORY_PROGRESS`; results `CATEGORY_STATUS`; problems `CATEGORY_ERROR`; trash reminder `CATEGORY_REMINDER`. |
| Do Not Disturb | Nothing requests DND bypass. |

## 4. Anatomy

```
 ┌─────────────────────────────────────────────────────────┐
 │ (●) Gallery · {channel subtext} · now          [thumb] ⌃ │  header (expanded only); small icon on bronze
 │     {Title, one line collapsed, 2 lines expanded}        │
 │     {Text, one line collapsed, up to 4 expanded}         │
 │     ━━━━━━━━━━━━●───────────────                         │  progress: segments, points, tracker icon
 │     [Action] [Action]                                    │  max 2 actions; text buttons
 └─────────────────────────────────────────────────────────┘
```

- Small icon: the job's glyph (sparkle, download, folder, hanger, export, trash, key, SD), monochrome. The system tints its circle with `setColor`.
- Large icon (thumbnail): only for photos the user just acted on (the move's first photo, the export stack, the outfit collage). Never on the lock screen. 40 dp, the system crops it.
- Big picture: only "preview ready", using the generated image itself (the user asked for it).
- Tracker icon: the same glyph, so the moving thumb on the bar says what is moving.
- Sub text: the channel name ("Moves, copies and exports"), so the expanded header reads as a place, not a status.

## 5. Every notification

Columns: **ID** (stable notification ID per job type; per-job jobs use a hash of the job ID), title, text (collapsed), expanded text where different, progress, actions (in order), tap target, public (lock-screen) version, lifetime.

### 5.1 Photo understanding (`understanding`)

Posted while the `mediaProcessing` FGS runs after the user taps "Finish now" (Explore › Index or the first-run sheet), or starts an equivalent explicit long run. **Amended 11 November 2026:** quiet background indexing through WorkManager also uses this channel. When the app is not visible and a bulk window is actually running, the worker posts a low-importance, determinate ongoing notification and removes it when the app returns, the work pauses or the window closes. It is a normal notification, not an FGS. Background indexing never interrupts, never sounds and never claims completion. The first full index waits for a charger, so its rows below are charging-only; the battery rows apply to explicit runs after the first full index has finished (top-ups, re-indexing after a model change, newly added sources).

| State | Title | Text | Progress | Public | Lifetime |
|---|---|---|---|---|---|
| Running, "Only while charging" on (or the first full index) | Photo understanding | 2,825 of 23,560 searchable · charging | determinate (searchable / visible photos) | In progress | ongoing |
| Running, charging-only off | Photo understanding | 2,825 of 23,560 searchable · indexing | determinate | In progress | ongoing |
| Running, work in flight | Photo understanding | 2,825 of 23,560 searchable · 240 processing · charging | determinate; `processing` is a sub-count | In progress | ongoing |
| Running, counts not reported yet | Photo understanding | Working on your photos. | indeterminate | In progress | ongoing |
| Waiting for a charger | Waiting for a charger | 2,825 of 23,560 searchable | determinate snapshot | Waiting | ongoing |
| Below the battery floor | Waiting for battery | 50% needed (now 31%) · 2,825 of 23,560 searchable | determinate snapshot | Waiting | ongoing |
| Battery Saver on | Paused | Battery Saver is on · 2,825 of 23,560 searchable | determinate snapshot | Waiting | ongoing |
| Thermal pause | Paused | Phone is warm · 2,825 of 23,560 searchable | determinate snapshot | Waiting | ongoing |
| Waiting for free space | Waiting for free space | 2,825 of 23,560 searchable | determinate snapshot | Waiting | ongoing |
| Paused by the user | — | **no notification** (the run's notification is removed with its service; the paused state lives in the app — People, Sources, Settings — and a new run clears any line a previous run left) | — | — | — |
| Using the phone | — | **no new line** (the last honest state stays; no nag) | — | — | — |
| Complete | — | **no notification** (the service stops; no "100%" trophy) | — | — | — |
| Finish now, out of budget | Finish now stopped | 2,825 of 23,560 searchable | none | Waiting | 2 h |

- One number everywhere: `searchable` is active-space vectors, `total` is the visible-photo count the All grid's title shows. The ledger's per-run `done` is engineer-only (`DebugIndexReceiver` logs it) and never appears in a notification or a screen. A ledger re-seed therefore cannot make the number go backwards.
- `processing` is shown only when a surface can prove in-flight work; absent means omitted, never the pass counter. The `:ml`-process Finish now service cannot read the catalog, so its copy names the state without a number.
- "Also on battery" / "Only while charging" is offered only after the first full index has finished. It flips the setting in place (the action label changes; the text updates), and is mirrored in Settings › Photo understanding. The battery threshold (default 50%) is user-set there; the text always states the current number.
- Battery saver, low battery (< threshold) or thermal ≥ severe stop the service; Gallery posts the matching waiting state once, not repeatedly.
- The battery-threshold note is part of the text, not a separate notification.

### 5.2 Model pack download (`downloads`, failures on `attention`)

| State | Title | Text | Progress | Actions | Tap | Public | Lifetime |
|---|---|---|---|---|---|---|---|
| Downloading | Downloading search pack | 312 MB of 590 MB, on Wi-Fi | determinate, tracker download | Pause, Cancel | `gallery://settings/models` | Downloading / In progress | ongoing |
| Waiting for Wi-Fi | Search pack is waiting for Wi-Fi | 312 MB of 590 MB downloaded. The rest needs 278 MB. | determinate, frozen, no tracker | Use mobile data, Cancel | same | Download waiting / Waiting for Wi-Fi | until resumed |
| Verifying | Checking search pack | Making sure the download is complete and unchanged. | indeterminate | none | same | Downloading / Checking | ongoing |
| Ready | Search pack ready | Search by description works on this phone now. | none | Try search | `gallery://search` | Download finished | 4 h |
| Failed: space | Search pack didn't download | It needs 590 MB free. 212 MB is available. | none | Free up space, Retry | `gallery://settings/models` | Download stopped | until dismissed or fixed |
| Failed: network | Search pack download stopped | The connection dropped at 312 MB. It continues on its own when you're back on Wi-Fi. | none | Retry now | same | Download stopped | until resumed |
| Failed: verification | Search pack was damaged in transit | Gallery deleted the bad copy and will download it again on Wi-Fi. | none | Download now | same | Download stopped | until resumed |

Pack names come from the catalog ("search pack", "people pack", "wardrobe pack"); sizes are the remaining bytes, not the total. "Free up space" opens Explore › Tools › Review storage (`gallery://tools/storage`), not system storage, so the user sees Gallery's honest reclaimable groups first.

### 5.3 Outfit preview generation (`previews_progress`, `previews_ready`, `attention`)

| State | Title | Text | Progress | Actions | Tap | Public | Lifetime |
|---|---|---|---|---|---|---|---|
| Queued, Wi-Fi only | Beach evening preview is waiting for Wi-Fi | Sends 3 item cutouts to OpenRouter when you're on Wi-Fi. (Included reference: "Sends 3 item cutouts and your reference photo to OpenRouter…") | none | Network settings, Cancel | `gallery://settings/generation/network` (the "Send queued previews" control, highlighted) | Preview waiting | until sent or cancelled |
| Sending | Creating Beach evening preview | Sending 3 item cutouts to OpenRouter, 1.2 MB | 3 segments Send 30 / Create 55 / Save 15, points at the joins, tracker hanger; Live Update chip "Sending" | Cancel | `gallery://outfit/{id}` | Creating a preview / Sending | ongoing |
| Creating | Creating Beach evening preview | OpenRouter is making it. Usually under a minute. | segment 2 advancing on elapsed time vs. the provider's median (never past 95% of the segment); chip "Creating" | Cancel | same | Creating a preview / In progress | ongoing |
| Ready | Beach evening preview is ready | Flat-lay from 3 items. Generated image; details may differ. | none; big picture = the preview | Open, Retry | `gallery://outfit/{id}/preview/{renderId}` | A preview is ready | 24 h; cancelled when opened in-app |
| Failed | Beach evening preview wasn't created | OpenRouter didn't respond in 2 minutes. Nothing was saved; your collage is unchanged. | none | Try again, Use another model | `gallery://outfit/{id}/retry` | A preview wasn't created | until acted on |
| Needs approval (cost) | Beach evening preview needs your OK | Estimated $0.31, above your $0.25 ask-first limit. It won't send until you confirm. | none | Review | `gallery://outfit/{id}/confirm` | A preview needs your OK | until acted on |
| Needs approval (disclosure changed) | Beach evening preview needs your OK | The provider or what's sent changed since you agreed. Review before it sends. | none | Review | same | same | until acted on |

- Failure text names the cause and what was not affected. Variants: "OpenRouter rejected the request: the model doesn't accept several images." (actions: Use another model, Make a flat-lay instead); "Your OpenRouter key was refused." (Fix key › `gallery://settings/generation/provider`); "Monthly cap reached ($5.00)." (Review cap). Gallery never switches provider or drops the reference silently (D20, generation-providers §2.8).
- "Network settings" is the shortcut the architecture requires (DG6). It opens Gallery's own setting, not the system's Wi-Fi panel.
- Sending is promoted only when the app is in the background; in the foreground the outfit chip already shows progress and no notification is posted.

### 5.4 Move, copy and import (`files`, partial results on `attention`)

Posted when a user-started operation is still running 4 s after it began, or the app leaves the foreground while it runs. Shorter operations only show the in-app snackbar.

| State | Title | Text | Progress | Actions | Tap | Public | Lifetime |
|---|---|---|---|---|---|---|---|
| Moving | Moving 480 photos to Goa 2026 | 212 of 480, about 2 min left | determinate, tracker folder; Live Update chip "44%" | Stop | `gallery://activity/{opId}` | Moving photos / 44% | ongoing |
| Copying | Copying 480 photos to SD card | 212 of 480, about 2 min left | same | Stop | same | Copying photos / 44% | ongoing |
| Importing | Importing from SD card | 86 of 1,204 copied to DCIM/Imported | same, tracker SD | Stop | same | Importing photos / In progress | ongoing |
| Moved | Moved 480 photos to Goa 2026 | They're out of Camera now. Undo works for the next hour. | none; thumbnail of the first photo | Undo, Open folder | `gallery://folder/{folderId}` | Move finished | 1 h (Undo window) |
| Copied | Copied 480 photos to SD card | The originals are still in Camera. | none | Open folder | same | Copy finished | 24 h |
| Imported | Imported 1,204 photos | From SD card into DCIM/Imported. The card wasn't changed. | none; stack thumbnail | View | `gallery://folder/{folderId}` | Import finished | 24 h |
| Partly done | Moved 476 of 480 photos to Goa 2026 | 4 weren't moved: Goa 2026 already has files with those names. They're still in Camera. | none | Review 4, Open folder | `gallery://activity/{opId}` (failed subset preselected) | Move finished with problems | until acted on |
| Stopped by user | Move stopped | 212 of 480 moved to Goa 2026. The other 268 are still in Camera. | none | Finish moving, Undo 212 | `gallery://activity/{opId}` | Move stopped | 1 h |
| Source removed | Copy paused: SD card removed | 212 of 480 copied. Put the card back to continue. Nothing was lost. | frozen | Cancel copy | `gallery://activity/{opId}` | Copy paused | until card returns (then resumes and re-posts progress) |
| No space | Move paused: not enough space | Goa 2026 is on the SD card, which has 120 MB left. 268 photos (1.4 GB) are still to move. | frozen | Choose another folder, Cancel move | same | Move paused | until acted on |
| Access lost | Move paused: Gallery lost access | Android stopped Gallery's access to Downloads. 212 moved, 268 still in Camera. | frozen | Allow access | `gallery://sources` | Move paused | until acted on |

- Cross-provider moves are copy → verify → delete; the text never says "moved" until the original is gone (spec §Folders).
- "Stop" finishes the current file, then stops; it is not an Undo. "Undo" reverses the completed part using the operation journal and posts its own progress if it takes longer than 4 s ("Undoing move: 212 of 480").
- Grouping: two finished file jobs within the shade collapse into the summary "2 file jobs finished" with each child line ("Moved 480 photos to Goa 2026", "Exported 12 photos").

### 5.5 Export (`files`)

| State | Title | Text | Progress | Actions | Tap | Public | Lifetime |
|---|---|---|---|---|---|---|---|
| Exporting | Exporting 12 photos | 5 of 12, full size JPEG, location removed | determinate, tracker export; chip "5/12" | Stop | `gallery://activity/{opId}` | Exporting / In progress | ongoing |
| Exported | Exported 12 photos | Saved to Pictures/Gallery exports with your edits. Location removed. | none; stack thumbnail | Share, Open folder | `gallery://folder/{exportsFolderId}` | Export finished | 24 h |
| HDR choice needed | Export needs a choice | 3 photos are HDR and this format can't keep it. Keep HDR as a separate file, or save them as SDR? | frozen | Review | `gallery://activity/{opId}` | Export paused | until acted on |
| Failed | Export stopped at 5 of 12 | Pictures ran out of space. The 5 finished copies are saved; nothing half-written was kept. | none | Choose another folder, Retry 7 | same | Export stopped | until acted on |

The text always states what the copy contains (edits applied, location removed or included), because the export is the only thing that leaves Gallery's protection.

### 5.6 Trash reminder (`trash`)

| State | Title | Text | Actions | Tap | Public | Lifetime |
|---|---|---|---|---|---|---|
| Before auto-delete | 6 photos leave Trash on Sunday | They'll be deleted for good on 12 Oct. Restore any you want to keep. | Review, Restore all 6 | `gallery://trash?expiring=2026-10-12` | Trash reminder | until the expiry date |

- Trigger: a daily WorkManager check finds items whose `DATE_EXPIRES` (MediaStore trash) or Gallery-trash expiry falls in the next 3 days. One notification covers every item expiring in that window.
- Never: for items trashed in the last 48 hours (the user knows), more than once a week, or for sources whose trash isn't time-limited. Setting: Settings › Trash › Remind me before photos are deleted (default on).
- No "Empty trash" or "Delete now" action, ever.

### 5.7 Storage and access (`storage`)

Posted only when a change affects work Gallery is doing in the background. Otherwise the change is shown in Sources and in context.

| State | Title | Text | Actions | Tap | Public | Lifetime |
|---|---|---|---|---|---|---|
| Access reduced during work | Photo access changed | Gallery can now see 212 photos you selected. Understanding the rest is paused. | Manage access | `gallery://sources` | Photo access changed | 24 h |
| Limited-access hint (opt-in, off by default) | New photos aren't in Gallery yet | You chose specific photos, so new ones appear only after you add them. | Add photos, Allow all | `gallery://sources` (Add photos opens the system selected-photos picker) | Photo access | 7 days; at most monthly |
| SD card removed mid-job | SD card removed during understanding | Its 1,204 photos stay listed. Understanding continues for internal storage. | Sources | `gallery://sources` | SD card removed | 2 h |
| SD card connected with new photos | (no separate notification: the understanding notification switches to "Adding photos from SD card" if it is running; otherwise nothing is posted) | | | | | |

The limited-access hint exists for people who choose selected-photos access deliberately and want a nudge; Settings › Photo access › Remind me about new photos (default off). Gallery cannot see new photos it wasn't given, so the copy never claims a count.

### 5.8 Never posted

- Incremental indexing of new captures, re-clustering, maintenance windows (C4), calibration.
- "Gallery is running in the background" without progress or controls.
- People suggestions ("12 suggested merges") — shown in People when the user opens it.
- Memories, "On this day", promotions, rating prompts, tips.
- Successes the user saw in-app (the snackbar is enough; a notification for the same event is cancelled).

## 6. States across the shade

| Situation | Shade result |
|---|---|
| Nothing running | Nothing from Gallery. |
| Understanding + a move | Live Update (move) at the top of the shade; understanding in Silent; status bar shows the move chip only. |
| Two moves finish in the background | One group in Silent: "2 file jobs finished" with both lines. |
| Preview ready while the user is in Gallery | No notification; the outfit chip changes to "Ready" and a snackbar offers Open. |
| Preview failed while in the background | `attention` notification in the main section, status-bar icon, no sound. |
| User swipes away an ongoing FGS notification | Work continues; the notification returns only when it finishes or fails. |
| Notifications denied | All of the above are shown in-app only; foreground services still run with the system's task-manager entry. |

## 7. Deep links and intents

All taps and actions use explicit `PendingIntent`s (`FLAG_IMMUTABLE`) into Gallery's single activity with an internal route extra. The `gallery://` strings below are the internal route names (also used by in-app navigation); only `viewer` routes are exported to other apps.

| Route | Destination |
|---|---|
| `gallery://settings/understanding` | Settings › Photo understanding (charging toggle, battery threshold, pause) |
| `gallery://explore/index` | Explore › Index coverage and Resume |
| `gallery://search` | AI Search, focused |
| `gallery://settings/models` | Settings › Model packs (download state, sizes, delete) |
| `gallery://tools/storage` | Explore › Tools › Review storage |
| `gallery://settings/generation/network` | Settings › Generation, "Send queued previews: Wi-Fi only / Any network" highlighted |
| `gallery://settings/generation/provider` | Settings › Generation › Provider and key |
| `gallery://outfit/{id}` / `/preview/{renderId}` / `/retry` / `/confirm` | Outfit, generated preview (spec §20), retry sheet, approval sheet |
| `gallery://activity/{opId}` | Recent file activity › this operation (progress, failed subset, Undo) |
| `gallery://folder/{folderId}` | Folder |
| `gallery://trash?expiring={date}` | Trash filtered to items expiring by that date |
| `gallery://sources` | Sources and recovery (spec §18) |

Actions run through a `BroadcastReceiver` or the job's service (Pause, Stop, Cancel, Undo, Restore, Use mobile data, Also on battery) without opening the app; actions that need a decision (Review, Network settings, Free up space, Manage access) open the app at the route.

## 8. Accessibility

- Title and text are complete sentences; TalkBack reads "Gallery, Moving 480 photos to Goa 2026, 212 of 480, about 2 minutes left, 44 percent". Use spelled-out units in `contentDescription`-free text only where the system reads them literally ("min" is read correctly by TalkBack; verify per locale).
- Progress is always also in the text; segments and points never carry meaning alone.
- Actions are verbs that stand alone ("Undo", not "Yes").
- No meaning in colour: failures use `CATEGORY_ERROR` and words, not red.
- Font scale 2.0: titles stay under ~45 characters so two lines suffice; the shade wraps, so nothing important is at the end of a long text.
- RTL: progress direction follows layout direction (system handles it); thumbnails mirror position automatically.
- Localisation: counts use plural resources (`1 photo` / `480 photos`), sizes use `Formatter.formatShortFileSize`, dates use the locale's short date.

## 9. Motion

Gallery controls no notification animation. Rules that affect perceived motion:

- Progress updates ≤ 1 per second, on whole-percent change, so the bar moves smoothly and never flickers.
- Indeterminate progress only during verification; everything else is determinate, because "Gallery knows how far along it is" is part of the voice.
- The creating stage advances on elapsed time against the provider's median, capped at 95% of its segment, so it never looks stuck and never claims to be done early.
- Reduced motion: no change needed (the system owns notification motion).

## 10. Implementation notes

- One `GalleryNotifier` in `:core:common` owns channels, IDs, throttling, grouping and the public versions; features post typed events (`JobProgress`, `JobResult`, `JobProblem`), never raw `Notification` objects.
- The understanding FGS posts its notification from the `:ml` process; it uses the same notifier code and the same IDs.
- Notification IDs: understanding `1001`, model downloads `1100 + pack`, previews `hash(renderId)`, file jobs `hash(opId)`, trash `1300`, storage `1400`, group summaries `1900 + group`.
- Cancel rules: opening Explore › Index cancels understanding results; opening the outfit cancels its ready notification; opening Trash cancels the reminder; completing a review cancels its problem notification.
- Progress updates are throttled to at most 1 per second per notification ID before `notify()` (the system rate-limits harder anyway), and only when the displayed text or the integer percent changes. The in-app mirrors of these jobs (Library status row, Explore › Index, export sheet) follow the CLAUDE.md performance rules: progress is passed as `() -> Float` and read in a draw lambda (`LumaLinearProgress`), counts use tabular figures (`fontFeatureSettings = "tnum"`) so "1,240 of 8,240" never shifts, and the row recomposes only when its state (running, paused, failed) changes, never per tick. The prototype now patches the same nodes in place each second; a regression shows as node churn in DevTools.
- Tests: snapshot the eight channels; robolectric tests for every state's title/text/actions/public version; a throttle test (100 updates/s → ≤ 1/s posted); a denied-permission test (work completes, nothing posted, in-app state correct).

## 11. Open decisions

1. Whether Live Updates should also cover the first-run "Finish now" understanding job when the user explicitly starts it and watches (it is user-started but long). Recommendation: no; it would hold the status-bar chip for hours.
2. The "Use mobile data" action for model packs: show the exact remaining size (current design) and also the user's data-saver state? Recommendation: if Data Saver is on, the action reads "Use mobile data anyway" and opens Gallery's confirm sheet instead of acting directly.
3. Whether to offer a single "Gallery activity" summary notification when three or more jobs run at once, instead of three progress notifications. Recommendation: yes for four or more, as a group summary, keeping each child.
