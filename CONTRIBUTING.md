# Contributing

Thanks for being here. Luma is a personal project, but it is built in the open — as open as a
private repo gets. This file is about making a change that fits the project instead of fighting it.

## Before you touch code

Read these, in order:

1. [`AGENTS.md`](AGENTS.md) — the operating contract, the current authorization and the rules that
   keep parallel work from stepping on itself.
2. [`docs/start-here.md`](docs/start-here.md) — the product, the map of the repo and the current
   task.
3. [`docs/quality-standard.md`](docs/quality-standard.md) and
   [`docs/development/workflow.md`](docs/development/workflow.md) — how the work is judged.
4. The feature doc for the module you are changing — [`docs/features/`](docs/features/).
5. If the change is visual, the [Gallery taste skill](.agents/skills/gallery-taste/SKILL.md). State
   your variance / motion / density dial before you design.

If those documents disagree with this one, they win.

## Set up

You need JDK 21, Android SDK platform 37 and build-tools 37. The full setup is in the
[Windows guide](docs/development/windows.md); the short version is in the [README](README.md#build-it).

```bash
./gradlew :app:assembleDebug
```

The design mocks are in Git LFS. `GIT_LFS_SKIP_SMUDGE=1` is a good default if you are only building.

## The loop

1. **Work on a small branch** unless the change belongs on `main`. The owner's latest instruction
   wins; `main` is the default integration point, not a prohibition on branches.
2. **Write the focused test first** when the behavior can be tested. Match the existing test style in
   the module.
3. **Keep the change scoped.** One idea per commit. Do not fold unrelated formatting or a second
   fix into the same commit.
4. **Format only what you touched.** Run Spotless/Ktfmt against the changed files, never a
   whole-tree `spotlessApply` on a shared dirty tree.
5. **Update the feature doc in the same commit** when behavior, an API, a decision or wiring changes.
   That rule is not optional here.
6. **Run one Gradle invocation at a time** on the shared Windows host. It is a memory constraint,
   not a style preference.
7. **Say what you actually checked.** "Tests pass" is not the same as "I ran tests, here are the
   counts, and this device or emulator was involved."

## Commands

```bash
# focused module tests
./gradlew :core:data:testDebugUnitTest
./gradlew :feature:search:testDebugUnitTest

# app-level
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
./gradlew spotlessCheck
```

On Windows, use `gradlew.bat`. Performance claims require the `benchmark` build type and a physical
device; a debug build is not evidence.

## Commits

Conventional prefixes, lowercase subject, imperative mood:

```text
feat(search): keep exact results visible while the visual phase loads
fix(people): give the next photo page a full page of lead time
docs(viewer): record the opening-flight ownership rules
perf(imageloading): develop thumbnails in the draw phase
```

Small, logical commits. If you cannot explain the commit in one sentence, it is probably two
commits.

## What not to do

- **Do not commit model weights.** They are ignored on purpose and keep their own licenses.
- **Do not commit secrets or personal data.** No keystores, `local.properties`, device dumps,
  library databases, personal photos or query logs.
- **Do not add a second downloader or cache** for model packs. One download per version is a
  product rule.
- **Do not modify device-global state** while testing. The owner's phone is a daily device, not a
  test bench. Read-only `adb` is fine.
- **Do not present a mock as a screenshot** or a target as a measurement.
- **Do not copy Google Photos code, artwork, templates or trademarks.** The reverse-engineering
  notes are evidence, not source.

## Pull requests

A good PR answers four questions:

1. What changed, and why?
2. How was it checked — commands, counts, device/emulator, limits?
3. Which doc moved with it?
4. What is still open?

Use the [pull request template](.github/PULL_REQUEST_TEMPLATE.md). Screenshots are welcome for UI
work, but crop out personal photos and device identifiers.

## Reporting a problem

Use the issue templates. For anything security-sensitive, follow [`SECURITY.md`](SECURITY.md)
instead of opening a public issue.
