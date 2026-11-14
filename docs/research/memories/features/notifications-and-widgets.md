# Notifications, widgets and deep links

[← index](../README.md) · [references](../references.md) · related: [resurfacing](resurfacing.md), [privacy](privacy-and-suppression.md), [on-this-day](on-this-day.md)

**Definition.** The out-of-app entry points into a memory: a notification, a home-screen widget, a deep link — and what happens when the memory is gone.

## Trigger

| App | Entry | Evidence |
|---|---|---|
| Photos | Notification resolved from a payload → state update → trampoline activity | G19 |
| Photos | Widget pinned by the user; redirect task on tap | G19 |
| Photos | Deep link `/link/memories`, `/link/memories-view`, `link/creatememory`, `/memories/settings` | strings |
| Snapchat | `MEMORIES_NOTIFICATION`, `NOTIFICATION_CHAT_FLASHBACKS`, `friendship_flashbacks_notification` | strings |
| Snapchat | `HOMESCREEN_MEMORIES_WIDGET`, `MEMORIES_WIDGET` | strings |

## Data

| Field | Where |
|---|---|
| Notification state | Photos `NotificationStateUpdateTask`, `MemoriesNotificationStateUpdate` |
| Expiry | `expired_notification_memory_count`; Snapchat `start_timestamp`/`end_timestamp` per friendship flashback |
| Throttle | Snapchat `MEMORIES_FEATURED_STORY_ARCHIVED_SNAP_NOTIFICATION_COOLDOWN_IN_MINUTES`, `…_LAST_SHOWN_TS_MS` |
| Opt-in | Photos `NOTIFICATION_OPT_IN_{AVAILABLE_MEMORIES,CELEBRATE_MEMORIES,NEW_MEMORIES,SHARING_AND_MEMORIES}`, `MEMORIES_SOUVENIR_NOTIFICATION_SETTINGS` |
| Prefetch | `MemoriesNotificationPrefetch` + `memoriesNotificationPrefetchDataUsageKib`; Snapchat `MEMORIES_FLASHBACK_STORY_PREFETCH`, `memories_android_featured_stories_max_prefetch_count` |
| Secondary display | `HideMemoriesOnSecondaryScreen` |

The prefetch event records **mobile data used by the notification prefetch**, i.e. the notification preloads media and its cost is measured. That is a product constraint, not a detail.

## Mechanics

### Scheduling
Not recovered. No interval, alarm or quiet-hours symbol was found in either memories package. Snapchat's cooldown-in-minutes key is the only time constant, and its default is unknown.

### Resolution
Photos: payload → `MemoriesNotificationResolverTask` → memory lookup → status (`ResolvedMemoryNotification{status=…}`). Local vs remote notification item types exist (`LocalMemoryNotificationItem`, `RemoteMemoryNotificationItem`), so both a locally generated memory and a server push can notify.

### Expiry
`expired_notification_memory_count` plus Snapchat's explicit `end_timestamp` mean a notification can outlive the story. Both apps resolve at tap time; Photos' trampoline closes if the API is disabled (`Memories API is not enabled, closing trampoline activity.`).

### Deep links
Photos' resolver (`MemoriesDeepLinkResolverTask`) handles on-demand memory deep links with explicit states (`ON_DEMAND_MEMORY_DEEPLINK_GET_MEMORY_STATE`, `…_OPT_IN`), and logs attribution failures (`No deep link campaign attribution found for memory data %s, skipping logging.`).

## UI

| Surface | Behaviour |
|---|---|
| Notification | Title + cover; prefetch may load the first video (`loadFirstUpcomingVideoForNotification…`) |
| Trampoline | Invisible activity that resolves then routes; must handle "gone" |
| Widget | Pinned by user (`MemoriesWidgetPinningActivity`); tap → redirect task; preview updates logged (`Memories widget exception updating preview`) |
| Secondary screen | Memories can be hidden there (`HideMemoriesOnSecondaryScreen`) |

`HideMemoriesOnSecondaryScreen` is the closest recovered thing to lock-screen privacy: a foldable/cover display is treated as a place where memories should not appear. It is not proof of notification redaction.

## Privacy

- A notification is an out-of-app leak: cover + title can reveal a person or place. Neither app's redaction policy was recovered; Snapchat's MEO entries are private by flag, but notifications for them were not observed.
- Re-check policy **at post time and at tap time**. A story can be suppressed between generation and delivery, or between delivery and tap.
- If expired or inaccessible, route to a current collection and explain — do not show an error dialog with the old title.

## References

[G1](../references.md#photos) · [G19](../references.md#photos) · [G14](../references.md#photos) · [S1](../references.md#snapchat) · [S4](../references.md#snapchat) · [S8](../references.md#snapchat) · [S10](../references.md#snapchat)

## Confidence

High that these components and counters exist (I: class and string inventory; D for the provider's trampoline gate). Low for scheduling, quiet hours, redaction and notification content rules.

## Luma notes

- Opt-in, off by default; quiet hours and a per-week cap defined by us (P).
- Default to a neutral title ("A memory from 2019") and a non-identifying cover on the lock screen; full detail only after unlock.
- Stable deep link by `story_id` + `item_id`, with a resolver that returns one of: ready, expired, suppressed, not-found.
- Do not prefetch video for a notification unless the user opted into rich previews; measure bytes as Photos does.

## Unknown

- Any scheduling algorithm or cadence.
- Whether titles are redacted by default.
- Widget refresh policy and whether widgets respect suppression.
- Behaviour when the app is in a work profile or the media permission is partial.
