<div align="center">

# Luma

**A gallery that gets out of the way.**

A native Android gallery built around speed, continuity, and intelligence that stays on the phone.

[![Android 29+](https://img.shields.io/badge/Android-29%2B-3DDC84?logo=android&logoColor=white)](#build-it)
[![Kotlin 2.4](https://img.shields.io/badge/Kotlin-2.4-7F52FF?logo=kotlin&logoColor=white)](#under-the-hood)
[![Jetpack Compose](https://img.shields.io/badge/Compose-Jetpack-4285F4?logo=jetpackcompose&logoColor=white)](#under-the-hood)
[![CI](https://github.com/mandeep511/luma/actions/workflows/ci.yml/badge.svg)](https://github.com/mandeep511/luma/actions/workflows/ci.yml)
[![Private preview](https://img.shields.io/badge/status-private%20preview-8A6D3B)](#status-honestly)

</div>

![Luma's All timeline](docs/assets/readme/hero-all.jpg)

Most galleries begin with a search box and a promise about the cloud. Luma begins with the photos
already on your phone: a date-first grid that opens immediately, a viewer that feels attached to
the tile you tapped, and search that can understand *"Asha in a white shirt at the beach"* without
sending the photo anywhere.

It is a personal project, built slowly and tested on a Pixel 9. It is not a finished product. The
code is here because the interesting parts — the image pipeline, the on-device AI scheduler, the
motion system, the way a gallery should feel — are easier to discuss when they are visible.

The product name is **Gallery**. **Luma** is the internal codename and the package prefix
(`app.luma.*`).

## A look around

These are design renders from [`design/mocks`](design/mocks), not screenshots of a shipped build.
They are the direction the app is being built toward.

| | | |
|:--:|:--:|:--:|
| ![Folders](docs/assets/readme/folders.jpg) | ![Explore](docs/assets/readme/explore.jpg) | ![Search](docs/assets/readme/search.jpg) |
| **Folders**<br/>The library as it actually is — internal storage, SD cards, collections. | **Explore**<br/>People, wardrobe, documents and the collections you made. | **Search**<br/>Words, dates, places, people and visual similarity. |
| ![People](docs/assets/readme/people.jpg) | ![Viewer](docs/assets/readme/viewer.jpg) | ![Editor](docs/assets/readme/editor.jpg) |
| **People**<br/>On-device grouping with review, not blind guessing. | **Viewer**<br/>One continuous motion from grid to photo and back. | **Editor**<br/>Frame, look, adjust, markup, then save a copy. |

## What works today

"Working" here means implemented and covered by host tests — not that every flow has been
qualified on every phone. The [verification ledger](docs/development/verification-ledger.md) is the
honest record.

| Surface | What it does | Where it stands |
|---|---|---|
| **All** | Date-sectioned grid, bounded timeline window, date rail, selection and batch actions | Working; physical smoothness still being measured |
| **Folders** | Physical folders, manual collections, organize, trash, sources and recovery | Working |
| **Explore** | People, wardrobe, documents and collections, in one browsable surface | Working; the space set is still growing |
| **Search** | Text, date, place, person filters, plus semantic and visual similarity | Implemented; relevance and full-library indexing are still being qualified |
| **People** | Face grouping with review and reversible corrections | Working; recognition accuracy is the open problem |
| **Viewer** | Paging, zoom, video, details, text selection and shared-element motion | Working |
| **Editor** | Frame, Look, Adjust, Markup, copy/paste edits, saved recipes; video trim/mute/rotation | Working; video export is stream-copy, not a full render pipeline |
| **Memories** | On this day, recaps, trips, people and themed stories | Working; device acceptance pending |
| **Create** | Collections and 2–9 photo collages from a live selection | Working; export acceptance pending |
| **Wardrobe** | Items and outfits from photos you already took, with optional generated previews | Experimental |
| **Locked** | A private, no-backup folder for photos that should not sit in the main library | Working on the emulator; Pixel pass pending |
| **Automation** | A small `luma` CLI over an adb-only command surface | Working |

The AI is deliberately conservative. Face groups can be reviewed and corrected. Search shows where
its evidence comes from. Nothing leaves the phone unless you start it, and the gallery still works
with no models installed.

## Under the hood

| Layer | What it is |
|---|---|
| **UI** | Kotlin 2.4 + Jetpack Compose, Navigation 3, and a small design system (`:core:designsystem`) with semantic tokens, not one-off styles |
| **Architecture** | One job per module: `:app` wires routes, `:feature:*` owns surfaces, `:core:*` owns data, media, images and AI |
| **Catalog** | Room 3 / SQLite, a keyset timeline, Paging where it fits, MediaStore and SAF adapters |
| **Images** | A custom bounded pipeline: lane scheduler, byte-bounded LRU, disk cache, HARDWARE bitmaps, viewport prefetch, draw-phase develop |
| **AI** | LiteRT models behind one scheduler in a separate `:ml` process: EmbeddingGemma 2, YOLO, YuNet/ArcFace, EdgeTAM and friends |
| **Performance** | Baseline profiles, macrobenchmarks, Perfetto traces, local telemetry and lint guards that fail known frame-time mistakes |

```mermaid
flowchart TB
    App[:app<br/>navigation and wiring]
    features[:feature:*<br/>All · Folders · Explore · Search<br/>Viewer · Editor · People · Memories]
    data[:core:data<br/>repositories and sync]
    db[(Room catalog)]
    images[:core:imageloading<br/>bounded thumbnail pipeline]
    ml[:core:ml<br/>the :ml process]
    sched[:core:ml-scheduler<br/>lanes and governor]
    models[(LiteRT model packs)]

    App --> features
    features --> data
    features --> images
    data --> db
    data --> ml
    ml --> sched
    sched --> models
```

Some choices that shaped it:

- **Photos first.** The grid is the product. Chrome is quiet, the dock is one surface, and the date
  is part of the page, not a floating filter.
- **Gestures never wait for inference.** AI work is scheduled around touch, scroll and video. An
  interactive query can preempt a background batch but never kills an in-flight native call.
- **Continuity is state, not animation.** Date, photo, selection and scroll position survive
  round trips and tab switches; the opening photo owns its motion until real pixels draw.
- **Reversible by default.** Trash has an undo. Edits are non-destructive recipes until you export.
  AI results carry source evidence and can be corrected.
- **Local first.** The library, vectors, face data and telemetry stay on the device. Generation is
  a separate, consent-gated path.

Deeper reading: [architecture](docs/architecture/) ·
[the lens motion language](docs/design/motion.md) ·
[ML runtime](docs/architecture/ml-runtime.md) ·
[root keep-alive](docs/architecture/root-keep-alive.md).

## Build it

You need **JDK 21**, **Android SDK platform 37**, and **build-tools 37**. The app targets API 37 and
runs on API 29 and up.

```bash
git clone https://github.com/mandeep511/luma.git
cd luma
```

The design mocks are stored in Git LFS. You do not need them to build the app:

```bash
# optional: only if you want the design PNGs
git lfs install
git lfs pull
```

If you want a smaller clone, set `GIT_LFS_SKIP_SMUDGE=1` before cloning. On PowerShell:

```powershell
$env:GIT_LFS_SKIP_SMUDGE=1
```

Point Gradle at your SDK with `local.properties`:

```properties
sdk.dir=C\:\\Users\\you\\AppData\\Local\\Android\\Sdk
```

Then build and install:

```bash
./gradlew :app:assembleDebug
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
```

On Windows, use `gradlew.bat`. The project is large; on a low-memory machine, run one Gradle
invocation at a time.

Useful checks:

```bash
./gradlew :app:testDebugUnitTest
./gradlew :core:model:test :core:common:test
./gradlew :app:lintDebug
./gradlew spotlessCheck
```

The AI features need model packs that are not committed here. The gallery browses without them; see
[`ml/README.md`](ml/README.md) when you want the models.

## Status, honestly

- **Active development, private preview.** This is not a signed release. Debug builds are what exist
  today, and release signing is not configured.
- **Host tests are not device qualification.** The ledger separates what ran, what was rebuilt, and
  what was measured on a phone. Performance claims belong on the benchmark build.
- **AI quality is unfinished.** Search relevance, face grouping accuracy, full-library indexing and
  sustained background drain are all still open. The app is designed to fail honestly while they
  are being worked on.
- **The design mocks are concept renders.** Some surfaces in them are further ahead than the build.
  The feature docs and [project state](docs/project-state.md) are the source of truth.
- **The project license is not chosen yet.** The repository is private until that changes.

## Docs

| If you want to… | Read |
|---|---|
| Get oriented in five minutes | [Start here](docs/start-here.md) |
| Understand the product | [Specification](docs/spec.md) and [the original brief](docs/brief.md) |
| Know why a decision was made | [Decisions](docs/decisions.md) |
| Work on a module | [Feature docs](docs/features/) |
| Understand the runtime | [Architecture](docs/architecture/) |
| See what is actually done | [Project state](docs/project-state.md) and [verification ledger](docs/development/verification-ledger.md) |
| Pick up the next task | [Open work](docs/development/open-work.md) and [roadmap](docs/roadmap.md) |
| Build on Windows | [Windows guide](docs/development/windows.md) |
| Browse the visual system | [`design/mocks`](design/mocks) and [`design/system`](design/system) |

## Working with agents

This repository is developed with AI coding agents under a written contract. That is unusual enough
to document rather than hide. [`AGENTS.md`](AGENTS.md) is the contract; [`docs/start-here.md`](docs/start-here.md)
is the map; the [verification ledger](docs/development/verification-ledger.md) records what was
actually run rather than what was intended.

If you are an agent reading this: read `AGENTS.md` first, then `docs/start-here.md`, then the feature
doc for the module you are touching. Preserve other people's work. Do not claim a measurement you
did not take.

## Assets and credit

The people and photos in `design/mocks` are stand-in imagery for the design renders. They are not a
real library, they are not shipped, and no Google Photos artwork, templates or trademarks are used.

Model weights keep their own licenses — some are non-commercial, and Ultralytics YOLO is AGPL-3.0.
Nothing here grants a license to those weights.

Built on a Pixel 9, mostly at night.
