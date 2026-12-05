# Navigation that settles; memories worth opening

Status: motion/memories direction approved by the owner on 3 December 2026. Update-latency
investigation added by explicit owner request in the same chat.

## Intent

For the owner opening Gallery one-handed to browse their own photos, the first feeling should be
recognition: “I remember this.” Photos carry the personality; controls keep the library within reach.
Dial: variance 5 / motion 4 / density 7. Preserve pearl light, Umber night, existing typography and
semantic tokens. This is native Kotlin/Compose work.

The best version opens directly on usable photos, stays spatially predictable while changing pages,
and offers a few actual memories as photographs rather than a line of system copy. Opening a memory
feels like picking up that photograph; leaving returns to precisely the same place.

## Findings and limits

- [DOCUMENTED, Gallery source] `AllNavigation.kt` passes `arrivalKey = null` to
  `LumaRootScaffold`. Other roots use the shared arrival layer. The layer wraps page content,
  including headers, and starts on placement rather than an explicit navigation event.
- [DOCUMENTED, Gallery source] `LumaPageArrival.kt` starts at alpha .86 and +6dp and runs for
  220ms; reduced mode still applies translation. Composition lifetime can cause launch/return
  entrances independently of the person's navigation intent.
- [DOCUMENTED, Gallery source] `LumaNavTransitions` suppresses host motion between roots. Child
  routes use a separate horizontal transition; photo overlays own their own flight.
- [DOCUMENTED, Gallery source] All's memory entry is a 48dp text row restricted to exact
  OnThisDay stories. Explore offers three small covers leading to the page rather than individual
  stories. The page ends with explanatory copy including “not a feed”.
- [DOCUMENTED, Gallery source] Existing types include anniversaries, recent week/month, named
  people across years, trips, places, similar shots, annual recap and themes. Story controllers
  already support title/cover edits, removal and suppression. Presence in the registry does not
  prove quality or availability in this phone's current feed.
- [OBSERVED, Pixel 9 screenshot] Google Photos shows a horizontal row of tall photographic covers,
  short titles over the image and the next cover peeking into view. Gallery's captured All surface
  shows the small anniversary text row. Private captures stay local under the workspace artifacts.
- [DOCUMENTED, reference APK] Resource root:
  `C:/Projects/reverse-engineering/binaries/gphotos/jadx-res/resources/res/`.
  `anim/photos_animations_fade_up_in.xml`: 2.5% Y displacement, 270ms deceleration; alpha 0→1
  over 150ms after 75ms. `anim/photos_animations_fade_in.xml`: 200ms alpha.
  These are available resources, not proof of which live tab invokes them.
- [DOCUMENTED, reference APK] `layout/photos_memories_gridhighlights_carousel_month_view.xml`
  is a horizontal RecyclerView with unclipped padding. The highlight card layout contains a
  center-cropped image, readability gradient, title and subtitle. Learn the hierarchy, copy no code
  or assets.
- [UNMEASURED] Google Photos tab timings and Gallery frame performance. The attempted navigation
  recording contains independent app changes and is invalid for timing attribution. Stop further
  phone interaction until there is an uncontested device window. No claim of smoothness from screenshots.
- REA was inspected and invoked; its runtime admission rejects installed Node 20.19.0 (requires
  22.23.4+, 24.22.1+, or 26.12.1+). Use existing JADX resources/source for this pass. Do not alter
  the read-only reference workspace or install a toolchain merely to repeat existing extraction.

## Approaches

1. Apply the existing arrival modifier everywhere. Cheap, but retains header movement, launch
   animation and composition-driven restarts. Does not meet the requested behavior.
2. **Recommended:** navigation owns when motion happens; each screen defines its stationary chrome
   and moving body. Reuse the memories repository and story editor, with photographic entry points.
   More wiring than a modifier patch, but correct across launch, return, interruption and restoration.
3. A new Memories root and a cinematic auto-playing feed. Gives more prominence at the cost of
   navigation changes, photo density and distraction. Does not fit the existing three-root contract.

Recommendation is the author's proposal, not recorded owner approval.

The owner subsequently approved the recommended direction. Builder review found three gaps,
resolved here: removals override gesture stability; insertions preserve the visible anchor; and
latency starts at provider publication, not shutter press.

## Library freshness and snappiness

Trace MediaStore notification → scheduled sync → provider read → committed catalog change →
timeline/folder invalidation → visible frame. Distinguish camera processing before publication
from Gallery's own delay. Audit in-app trash/delete/restore, external changes, edits, foreground
resume and rapid repeated operations. Fix demonstrated causes, not assumed timing bottlenecks.

Continuous notifications must not starve sync until a quiet period. Coalesce work with a bounded
latest-value schedule, immediate first delivery and one pending follow-up during an active pass.
Background EXIF enrichment must yield to requested fresh-media reconciliation at safe committed
boundaries. Keep partial-grant and disconnected-volume handling: absence under restricted access
is never evidence permitting deletion.

New rows should publish promptly while retaining the visible photo and offset when scrolled;
do not force a scroll to the newest item. During active direct manipulation defer geometric
insertion until a safe boundary, with a quiet new-photo affordance if needed. Deleted, hidden,
revoked or unavailable media must immediately disappear or become a neutral unavailable surface,
even during gestures. Only additions and reorderings may wait for a stable shelf boundary.

Verify sustained notification bursts make bounded progress, a trailing notification is retained,
no overlapping sync passes occur, EXIF work is resumable after preemption, and mutations/insertions
reach each visible surface without refresh or navigation. Record measured latency separately from
proposed responsiveness targets; never claim speed based only on a reduced debounce constant.

## Motion contract

| Event | Behavior |
|---|---|
| Launch, process restore, activity recreation | Paint current root at rest. No page entrance. Loading/image readiness remains honest. |
| All ↔ Folders ↔ Explore, dock tap | Header and dock stay at rest. Incoming body settles from +6dp and .92 alpha to rest over 200ms. No scale, stagger or per-tile motion. Values are proposed tuning starts. |
| Root swipe | Body tracks the existing gesture directly. Do not layer a lift on a gesture already in progress. Commit/cancel preserves scroll, selection and header state. |
| Reselect current root | Existing scroll-to-top behavior; no entrance replay. |
| Folders / Collections local switch | Local body replacement only; header and segmented control stay stable. |
| AI Search open | Distinct child destination entering from logical end (right in LTR), back reverses it. Keep the existing child transition budget initially; tune from actual capture. Avoid simultaneous circle morph and host slide owning the same pixels. |
| Child return / viewer return | Reveal retained underlying content at rest, preserving anchors. Photo flight remains the signature animation. |
| Rapid root taps / Back during open | Latest destination wins. Retarget/cancel running motion; no queued animation or input lock. |
| Reduced motion / system animations disabled | Zero travel and scale. Reduced preference permits a short opacity transition; system duration scale zero renders at rest immediately. |

One owner issues a root activation reason/token; it distinguishes initial display, user tab change,
gesture commit and child return. Bodies consume it without tying motion to repository emissions or
recomposition. Keep animation reads in drawing layers. Do not animate grid layout, decode work or
header bounds. All's scrolling date headings still scroll normally: stationary here means no
entrance transform, not a new permanently pinned title.

## Memories surfaces

```text
All                              Memories                 Story
All                  settings    Memories        settings  close    progress    more
22,067 photos                    [large real cover]       [photo, fitted safely]
Memories             See all      This time last year      short title / date
[photo + title] [photo + title]   [two smaller covers]      previous         next
         next cover peeks         [more varied stories]    share photo / view in All
3 Dec 2026 ──────────
[unchanged dense timeline]
```

### Discovery on All and Explore

Owner amendment, 3 December 2026 (same day): Explore no longer duplicates the photographic shelf.
All alone owns the shelf; Explore keeps one quiet page-level row with the honest state line, so the
page and its settings stay reachable when the shelf is off or empty. The paragraph below records the
original approved proposal and is superseded only on that point.

- Replace the anniversary-only text row with a compact horizontal photographic shelf in the
  existing scrolling header item. Proposed card size 144×176dp, 12dp gap, at most six stories;
  final sizing is a builder call constrained by phone density and readable text.
- Use real cover, short title and optional date/year line; a quiet contrast scrim is functional.
  One partial next cover signals horizontal browsing. No decorative patterns, fabricated names,
  social counts, rings or “AI” badges.
- “See all” opens Memories. Each cover opens its own story using measured source bounds. Person
  stories retain their person route until the shared story path supports equivalent behavior.
- Use the existing ranked feed, respecting enabled types, suppression and `showOnAll`. Cap the
  shelf; do not add a generator or run ML on navigation. Allow eligible non-anniversary stories.
- Feed refresh must not insert or reorder covers under an active gesture. Preserve keys and anchor;
  keep visible content until the next safe refresh. Do not shift the grid while scrolling.
- When no ready covers exist, omit the photographic shelf. Keep Memories reachable through Explore;
  no large empty carousel or repeated prompts on All. Respect opt-out on both entry surfaces.
- Explore uses the same cover presentation and story actions, with a page-level Memories link.
  One component family and one mapping rule own titles, thumbnail requests and accessibility.

### Memories page

- One leading photographic story, followed by smaller stories arranged as an adaptive pair/list.
  No repeating 4:5 poster down the entire page. Bound thumbnail requests to actual rendered sizes.
- Title and time describe the memory; technical reasons and generation details belong in “About
  this memory”. Remove defensive footer prose. Do not imply the feed is exhaustive.
- Preserve rename, change cover, remove from memory, hide/not now and Undo. Removing a memory item
  never deletes the original. Hidden people/dates must not appear in a cover or a share action.
- Empty: “No memories yet” with “Browse photos”; disabled state names all memories being off when
  all creation types are off, rather than claiming only anniversaries matter. Loading and failure
  use the existing state model and retry; cached covers stay visible during refresh.

### Story experience and feasible feature work

- Retain manual advance for this scope; no unsolicited slideshow timer. Explicit previous/next
  controls accompany horizontal paging so assistive technology does not require gestures.
- Add “Share photo” for the currently displayed original through the existing platform sharing
  seam. The action opens the Android chooser only after the user's tap; it does not send anything
  automatically. Sharing a rendered movie/story is out of scope.
- Keep title and cover editing; improve their reachability in one secondary menu. Persist edits
  through regeneration using existing repository invariants.
- Maintain cover-to-story continuity, correct Back, unavailable-media handling and return to the
  same shelf card/page anchor. Never animate toward stale bounds after configuration change.
- Audit actual provider eligibility first. Fix demonstrated exclusion/empty-state bugs; do not add
  speculative clustering, generated captions, cloud inference, music, collaborative albums or a
  new memory database in this change. Existing trip/theme/person output needs evidence before
  presenting it as reliably available.

## Implementation boundaries

Work in the active `app` main worktree and preserve its substantial unrelated dirty baseline.
Motion touches root activation/navigation, root scaffold, page-arrival foundation and the three
screen body seams. Memories touches its shared entry surfaces, page/story UI, state copy and sharing
wiring. Reuse existing repositories, image pipeline, navigation and semantic design tokens.
No schema, model, scheduler or GPU changes are proposed.

Before implementation, reconcile the accepted contract into `docs/spec.md`, `docs/design/motion.md`
and affected feature docs. The existing motion document's blanket scale/no-travel entrance rule is
superseded only for the owner-requested root body switch. Do not rewrite unrelated dirty changes.

## Acceptance and verification

1. Focused tests: launch/restore at rest; tab token issued only for a real switch; reselect and child
   return do not replay; rapid taps resolve to latest root; reduced mode has zero translation.
2. Memory mapping tests: non-anniversary ready stories discoverable; opt-out and suppression
   respected; no fake empty/disabled state; stable IDs and edits retained.
3. Compose checks: root header stationary during sampled switch frames, body moves alone, shelf
   remains accessible at large font, unavailable cover falls back honestly, no overlapping targets.
4. Run one Gradle invocation at a time, scoped compile/tests then assemble; format only owned Kotlin.
   Separate build, tests, lint, visual/runtime and performance outcomes. Do not claim unrun gates.
5. Device window: capture launch, each tab direction, Search/back, rapid taps, viewer round trip,
   memory editing and chooser cancellation. Do not change global device settings or send shares.
6. Physical performance requires the benchmark build and real frame data; compare before/after with
   the same device/library. A debug build or APK duration is not smoothness evidence.

Builder discretion: final dp sizes within the stated density, adaptive breakpoints, exact reusable
component names, and proposed animation tuning after measurement. Changes to navigation roots,
automatic playback, external sharing behavior or memory privacy require a new product decision.

## Taste review (proposal, not shipped score)

Specificity 5; coherence 4; hierarchy 4; restraint 4; ergonomics 4; continuity 4; honesty 5;
performance 4; memorability 4; medium fit 5 = 43/50. Runtime and visual verification can lower this
score; it is not evidence that an implementation passes.
