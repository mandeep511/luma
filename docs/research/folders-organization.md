# Folders, organization and cleanup — research / interaction specification

7 October 2026. Permanent navigation is **All / Folders / Explore**. Folders remains a clear photographic browsing surface; advanced maintenance appears in contextual actions or Explore → Tools. This report complements `all-timeline.md`.

## Product insight

A gallery folder is simultaneously a familiar place, a storage location, a source of imported clutter, and sometimes a misunderstood “album.” Solving this requires precise semantics beneath calm presentation. Users should be able to make a library understandable without reorganizing files consumed by another app. Beauty is the reassurance that everything has a place and operations do exactly what their labels say.

## Evidence ledger

| Problem | Primary/community evidence | Strength and caveat | Design implication |
|---|---|---|---|
| Hundreds of flattened leaf albums erase an existing hierarchy | Aves #511 describes >500 albums; #592 and #910 request nested navigation/filtering; Fossify #593 requests parent grouping | Repeated specific requests; not a population survey | Preserve physical hierarchy and offer a fast flat view; include parents without direct photos |
| Even hierarchy can introduce a redundant storage-root tap | Fossify #119 | Single feature request | Home may show chosen roots; do not force an empty Internal → Pictures chain |
| External source navigation is hard to discover | Fossify discussion #377 describes SD/USB problems and a source switch concealed behind “Internal” | Multiple participants; issues differ and causes unverified | Explicit labeled source control and connection/access status |
| Excluding clutter is confused with hiding everywhere | Reddit audiobook-art complaint and Samsung/Xiaomi folder exclusion threads | Recurring qualitative accounts; current OEM behavior varies | App-only exclusion is default; OS media exclusion is advanced and explained |
| Hiding can leak through secondary views | Fossify #1070 reports hidden-folder favorite remains visible | Specific bug report; not independently reproduced | Privacy/exclusion policy must be global across search, favorites, people, widgets and cleanup |
| Two visible duplicates can be one physical file | Fossify #440 reporter says deleting either visible entry deletes both | Specific report labeled needs-reproduction; claimed AI diagnosis is not evidence | Reconcile index aliases separately from actual duplicate-file deletion |
| Shared/cloud references are not local copies | Ente storage optimization and sharing FAQ | Official product semantics, not Android filesystem behavior | Virtual album removal, physical deletion and unlinking need separate verbs |
| Large deletion batches can degenerate into repeated consent | Ente #10875 describes repeated Allow prompts and incomplete tracking | User issue report; hypothesized cause unverified | Checkpoint operation completion and reconcile OS outcomes before retry |
| A photo can vanish from a gallery without being deleted | Aves FAQ lists missing registration, exclusions, hidden paths, formats/OTG; Android docs establish permissions/source limits | Official project explanation + platform constraints | Diagnose access, visibility and indexing before proposing recovery |

No source demonstrates that users want a feature-heavy file manager home screen. The proposal instead makes advanced semantics available at the point of need.

## Folder home: composition and information hierarchy

A compact `Folders` header, a Folders / Collections switch and one small source/view control. Below: optional **Pinned** section containing a few user-chosen destinations, followed by **On device** folder grid. User-created **Collections** occupy a clearly labeled subordinate section or accessible view switch; they must not masquerade as physical directories. Avoid simultaneous rails for Recently visited, Favorites, Collections, People, Storage and Cleanup on the default home.

Cards have one stable photographic cover, name, media count and a secondary provenance caption when it resolves ambiguity. Examples: `Camera — Phone · DCIM` and `Camera — SD card · DCIM`. If two identically named folders share a volume, show the shortest distinguishing parent path. Cover labels sit on an opaque or controlled-scrim region with assured readability; no text across arbitrary bright pixels. A folder with child folders receives a small folder-group glyph and a caption such as `6 folders · 420 items`; the media count specifies whether it includes descendants.

Cover choice starts with a cached deterministic eligible image. Let the user choose a cover, switch to a neutral cover, or pin an image. Never select a random new cover on every render or promote a face automatically from hidden/private content. Refresh covers only when the chosen media is removed or user asks. Cards show a quiet unavailable/permission badge only when relevant. Video count or storage size is available in list mode/details, rather than five overlays per card.

Grid/list switch lives in View controls. List mode gives long folder names and paths room and helps dense hierarchies. Folder ordering supports Name (with documented natural-number behavior), Recently updated, Count and Custom for pinned items. Custom ordering is an explicit arrange mode, not a long press that competes invisibly with selection. Don't silently reorder pinned tiles after new media arrives.

## Two navigation modes, one consistent object model

**Browse folders** preserves hierarchy. Parent folders appear even if photos only exist beneath them. Opening a parent first shows direct children; a `Show all inside` action reveals a unified descendant grid. The mode is named and counts are clear. Breadcrumbs show the current destination with parent navigation; long hierarchies collapse intermediate segments into an expandable list. Android Back returns one actual navigation step with restored position.

**All folders** is a searchable flat index useful to users who remember names. Search matches aliases, names and paths. Results show context, not a hundred anonymous `Images` cards. The app remembers view preference per user without locking them into either mental model.

User-selected roots skip unhelpful `Internal / Pictures` wrappers. A root choice changes presentation only, not files or permission. Storage/source selector says `Phone`, `SD card`, `USB drive`, `Added folders` rather than relying on an unmarked dropdown hidden in a title. Connect/add flow uses actual Android picker capabilities; a promise of unrestricted root access is inaccurate.

## Precise organization vocabulary

| Object / action | Meaning | Storage effect |
|---|---|---|
| Folder | Real provider/directory location containing files | Files physically reside there |
| Collection | User-curated references to photos from any folder | No copied files |
| Smart collection | Saved rule/query with editable criteria | Membership changes as matches change |
| Folder group | Presentation grouping of folder shortcuts | Original hierarchy unchanged |
| Add to collection | Add a reference | Original remains in folder |
| Remove from collection | Remove reference | Original remains on device |
| Move to folder | Change location / copy then remove when needed | Original path changes |
| Copy to folder | Create another physical file | Additional storage consumed |
| Hide from All | Display exclusion within this app | Files remain accessible elsewhere |
| Exclude from this app | Suppress in app surfaces by explicit scope | No file security |
| Protect in vault | Import into encrypted private storage if implemented | Distinct custody/recovery implications |
| Trash | Recoverable removal when source supports it | Storage may remain occupied until expiration |
| Delete permanently | Irrecoverable provider deletion | Distinct confirmation |

Folder groups need no separate top-level “Spaces” tab. A group can be named Travel and reference several folder roots. AI may suggest a grouping, but applying it reorganizes shortcuts only. An optional folder alias (“Summer in Goa”) makes awkward directory names readable without renaming a WhatsApp-managed directory. Details always reveal the real path and source.

A collection rule can combine `person + date + source`, but machine recognition makes it dynamic, not a guarantee. Exporting app metadata (collections, aliases, pins, exclusions, corrections) should be available as a portable manifest with clear restore capability; this is product data protection, not a claim that originals are backed up.

## Organization innovations worth prototyping

1. **Destination drawer:** when selecting media and choosing Organize, show recent destinations, pinned folders and collections together but labeled by action type. Search can create a named collection immediately. To create a physical folder, make the source/parent explicit before commit.
2. **Sort a little:** a session-based organizer presents unsorted/new-to-library media and a short shelf of chosen destinations; each action is undoable. Users can leave anytime and resume. No moralizing clutter score or streak.
3. **Rule rehearsal:** an optional “Put future matching items here” proposal shows a sample and affected count. Start as a smart collection rule. Automatic physical moves of app media need stronger ownership constraints and should not be a default feature.
4. **Folder growth insight:** folder details show which source is growing and which recent media accounts for it. A simple “Review last 30 days” action is more useful than a scary capacity dashboard.
5. **Missing photos diagnosis:** reachable from Folder overflow / source sheet. Check limited access, disconnected source, app exclusion, provider visibility, unsupported format and indexing state. Say `This folder is excluded from All`, not `Your photos are lost`. Only request new permission or rescan the relevant source when appropriate.
6. **Preview group rather than mutate hierarchy:** moving several folder cards into a UI group gathers shortcuts; moving files is a different contextual action. Distinguish the two during drag with a visible verb.
7. **Inbox without migration:** expose a virtual Recent arrivals review queue for screenshots/downloads and newly imported media. Clearing from queue means reviewed, not deleted or physically filed. Avoid universal “uncategorized” claims when files already live in carefully organized physical folders.

## Hiding, exclusions and privacy

Default hide behavior is app-only and can independently control All visibility and folder-grid visibility. A folder excluded from All may remain deliberately accessible under Folders; an app-wide exclusion is different. Make scope clear in a small sheet and provide one reliable place to inspect all exclusions.

`.nomedia` influences Android media indexing and can affect music/video/backup apps. It is not encryption or a file-manager access barrier. Offer it only as a clearly labeled advanced action when writable, showing impacted descendants and the fact that OEM behavior can vary. Do not create it silently when the user chooses Hide from All. Never hide an entire root because a child was selected accidentally.

If a vault is implemented, it requires encrypted originals and indexes, key management, original deletion confirmation after verified import, recovery/export plan and behavior on uninstall. A biometric prompt around an ordinary directory is not proof of encryption. Vault content must be absent from ordinary covers, search, people clusters, wardrobe, recommendations, recent tasks screenshots and shared cached previews until explicitly unlocked. Sensitive folders must not appear as cover sources merely because they have the newest image.

## Cleanup: reviewable evidence before any removal

Explore → Tools → Review storage is the main entry; folder details offers scoped Review. Cards show conservative actionable groups: Exact copies, Similar shots, Large media, Screenshots, and possibly temporary downloads. No red “optimize everything” CTA and no AI automatically deleting presumed bad memories.

The crucial distinction is three layers:

- **Duplicate index aliases:** two rows resolve to one backing object. Repair/display reconciliation should not propose freeing bytes or delete that object.
- **Byte-identical copies:** separate physical files with equal verified content. Group by strong content hash after cheap candidate filtering; retain source metadata/provenance. Hash equality is not merely an embedding score.
- **Visually similar variants:** different moments, crops, edits or compressed copies. Label Similar; require review. A sharper frame may lose the only smiling face or meaningful event.

Show side-by-side/full-detail comparison, image dimensions, file size, capture date, folder, edit/version relationship and favorite/collection membership. Keeper defaults are suggestions; favor reviewed originals, richer metadata and user-selected preferences, not just largest byte count. Preserve burst/RAW-JPEG and motion-photo sidecars as linked asset relationships. “Keep highest resolution” is insufficient when one is an upscaled derivative.

Each cleanup preview states **actual files to remove**, estimated bytes and affected physical folders/collections. Let users keep one copy per folder/source where location itself is intentional. Physical Android directories cannot be assumed to receive safe symlinks substituting retained copies. Ente uses references within its own album model; that is inspiration only. App-owned virtual collections can remap references to an explicitly chosen retained exact copy; similar-photo substitution requires permission and should not rewrite meaning automatically.

Protect favorites, manually edited assets and selected important folders by default from preselected cleanup actions, while still allowing user review. Never label screenshot receipts/documents as disposable merely because they are screenshots. Blur, low light and sensitive content are review cues, not deletion criteria.

Storage reclamation claims need accuracy: trashed bytes may still occupy the device; app cache clearing does not remove originals; deleting a local copy without verified backup could remove the only copy. Do not ship “Free up backed-up photos” until a backup provider and verification contract actually exist. Unsupported backup state says Unknown, not Safe.

## Durable move/copy/trash transaction UX

Destination review: selected file count, source(s), destination breadcrumb, operation verb and collisions. Default collision behavior keeps both using a safe new name; never silently overwrite. Offer Skip / Keep both / Replace only with enough detail and scoped apply-to-all choice. Already-in-destination is a no-op identified as such; prevent moving a parent into its descendant.

Cross-volume move is a copy-and-remove workflow. The job must verify destination completion before deleting source and record per-item outcomes. When destination verification succeeds but source removal is denied, say `Copied 12; originals still present`, not `Moved 12`. Avoid retrying copies already completed. Same-provider rename/move capabilities vary, so progress/reversibility comes from provider capability, not assumptions.

An operation ledger supplies progress, destination, Pause/Cancel when safe, completed count and failed subset. Cancellation cannot undo already committed deletion magically; label partial results. Process death, SD removal, insufficient space or consent denial must leave a resumable ledger. Preserve failed selection for retry, with thumbnail identity intact.

Trash shows source, expiration where available, original folder and actual restore capability. Restore to original path when possible; if folder is missing/collision exists, offer recreate or select new location. SAF providers may not implement the same trash behavior as MediaStore. A custom app trash copy consumes space and needs a consistent lifecycle; decide explicitly, do not promise every source has a 30-day bin. Permanent delete is visually and verbally separate.

## State and performance contract

| State | Surface response | Invariant |
|---|---|---|
| Hundreds of folders / initial scan | Cached/partial cards usable immediately; source detail tracks progress | No whole-tree recursion before first tap |
| Parent has no direct photos | Child folder cards and descendant count | Parent still navigable |
| Empty user-created folder | Neutral cover, empty-state import/move actions | Folder does not disappear solely due to zero media |
| Identical leaf names | Distinguishing path/source caption | Never identify by name alone |
| Source offline | Reconnect badge; cached metadata clearly unavailable | Do not treat offline as deletion |
| Read-only/limited permission | Browsing works; Organize explains available actions | Never fake successful move |
| Cover removed/hidden | Neutral/next eligible cached cover | Privacy policy overrides cover preference |
| Hide/exclude | Scope preview, undo, exclusion management | All secondary surfaces obey policy |
| Cleanup unindexed | Partial coverage named; exact/manual browsing still works | No “nothing to clean” certainty |
| Move partial failure | Completed/copied/not-removed/failed counts | No source deletion before verified destination |
| Consent denied | Restore interactive state and selected subset | No endless dialog retries |
| Restore collision | Keep-both/recreate/choose destination | No overwrite by default |

Engineering should incrementally maintain a folder hierarchy/index and descendant aggregates, bound cover thumbnail loads, and avoid reading every file to calculate visible folder counts during rendering. File hashing and semantic cleanup are cancellable background queues that yield to touch/UI and thermal pressure. Query visible rows and adjacent cover thumbnails; never eagerly decode all covers. Do not animate every card on every resume. Sort pin order deterministically and cache destination/search lists without stale permission assumptions.

Accessibility: 48dp action targets, full folder/path labels in semantics, no swipe/drag-only actions, accessible arrange buttons, keyboard navigation and destination selection. Hover previews on stylus/mouse are supplemental. Folder group expansion and card-selection transitions preserve focus. Large text can switch to a list rather than truncating every label. Every state needs normal/pressed/focused/selected/disabled/loading/error variants with non-color cues.

## Priorities and validation

P0: source-aware real folder grid; hierarchy + flat view; cached deterministic covers; aliases/pins; truthful folder versus collection semantics; explicit Move/Copy; trash/recovery capability; partial-failure ledger; global exclusion policy.

P1: smart collections, visual groups, organizer sessions, exact-copy review, large media review, scoped missing-media diagnosis, metadata export/restore.

P2: similarity-assisted review and rule rehearsal. Automatic physical reorganization should remain a constrained advanced feature until tested.

Test 500+ folder corpus with deep nesting, duplicate names and multiple volumes; 30k/100k media; directory rename outside app; unplug/replug during transfer; revoked SAF grants; permission denial; process death midway; full destination; collision and canceled OS consent. Validate no UI tap stalls, no silent original loss, accurate source counts, completed-byte claims and restoration of folder/grid anchors. Usability sessions should include both timeline-first and folder-first organizers, and users who distinguish Photos albums poorly from directories. Measure time to find same-named folder, correctly predict storage effect, reorganize ten images and recover a partially completed transfer.

## Sources and evidence limits

- Official Android shared media, writes/trash/volume behavior: https://developer.android.com/training/data-storage/shared/media
- Official Android SAF tree grants/restrictions: https://developer.android.com/training/data-storage/shared/documents-files
- Official Android MediaStore `.nomedia` and URI API reference: https://developer.android.com/reference/android/provider/MediaStore
- Aves hierarchy #511: https://github.com/deckerst/aves/issues/511
- Aves explorer #592: https://github.com/deckerst/aves/issues/592
- Aves folder filtering #910: https://github.com/deckerst/aves/issues/910
- Aves official FAQ visibility and dynamic albums: https://github.com/deckerst/aves/wiki/FAQ
- Fossify nested folders #593: https://github.com/FossifyOrg/Gallery/issues/593
- Fossify chosen roots #119: https://github.com/FossifyOrg/Gallery/issues/119
- Fossify improved nesting #1133: https://github.com/FossifyOrg/Gallery/issues/1133
- Fossify SD/USB discussion #377: https://github.com/orgs/FossifyOrg/discussions/377
- Fossify duplicate entries #440: https://github.com/FossifyOrg/Gallery/issues/440
- Fossify hidden favorite leak #1070: https://github.com/FossifyOrg/Gallery/issues/1070
- Fossify 30k-image folder input stalls #1092: https://github.com/FossifyOrg/Gallery/issues/1092
- Ente repeated delete consent #10875: https://github.com/ente/ente/issues/10875
- Ente official exact versus similar cleanup/reference behavior: https://ente.photos/help/photos/features/albums-and-organization/storage-optimization
- Ente exact deduplication: https://ente.photos/help/photos/features/backup-and-sync/duplicate-detection
- Ente sharing/ownership semantics: https://ente.io/help/photos/faq/sharing-and-collaboration
- Reddit app-only hiding need / audiobook cover side effects: https://www.reddit.com/r/AndroidQuestions/comments/1hk0ow3/is_there_a_way_to_prevent_images_from_showing_up/
- Reddit Xiaomi hiding inconsistency: https://www.reddit.com/r/Xiaomi/comments/1chkkbb/
- Reddit local versus other-app visibility: https://www.reddit.com/r/androidapps/comments/m9a8kw/
- XDA OEM/SD `.nomedia` inconsistency: https://xdaforums.com/t/android-12-s20fe4g-nomedia-files-ignored-by-mediastore-gallery-on-sd-card.4398391/
- GrapheneOS indexing/hiding discussion: https://discuss.grapheneos.org/d/25147-nomedia-file-not-hiding-images-in-default-gallery-app-as-expected/3

Community issues/forums establish observed friction and desired workflows; no bug mechanism or frequency is assumed. Some source excerpts came from search indexing rather than complete discussion histories. Ente cleanup page contains inconsistent platform-availability wording for Similar images; this report relies only on the explicit exact/similar distinction and its app-specific reference semantics. Do not transfer its cloud behavior to Android storage without implementation evidence.
