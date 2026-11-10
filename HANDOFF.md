# Handoff for the next agent

Continue **Gallery**, a native Kotlin/Jetpack Compose Android gallery (internal name Luma). Make a scattered photo library feel effortless through craftsmanship, continuity, speed and useful on-device AI. This handoff supports the next implementation resume; the current documentation task leaves app implementation paused.

## Get up to speed

Read [start here](docs/start-here.md), [current state](docs/project-state.md), [roadmap](docs/roadmap.md), [AGENTS](AGENTS.md) and [workflow](docs/development/workflow.md). Read the [original brief](docs/brief.md), [quality standard](docs/quality-standard.md), [spec](docs/spec.md) and the affected feature/screen/motion contracts before decisions. Use the [Windows guide](docs/development/windows.md) for this machine. These documents carry the context; old chat, ignored runtime folders and parent archives are optional corroboration.

## Carry the founder's standard into every decision

These are the user's words; spelling is preserved:

> Think highly creatively, don't let sloppy, bare minimum, first thought creative effort win in your decisions.

> everything should be beautifully placed such that it's intuitive and not in the face.

> We need super useful AI features to be sprinkled accross the app in right places with beautiful UI and geniunely helpful UX that feels like it just works.

> every minnor to major thing should be thought of and polished for smoothness, UI, UX, space, performance, and quality

Walk the person's actual task before coding: what are they trying to do, where will they look, what happens when it fails, and what context should survive Back? Review placement, reach, accessibility, both themes, cancellation, restoration and large libraries. A beautiful screen with fake results or silent taps is unfinished.

## Work next, in parallel where independent

1. Protect the saved working tree and establish its integration baseline: substantial tested code is absent from the pre-consolidation source baseline. Preserve others' edits; curate coherent dependencies rather than resetting or bulk-staging.
2. Start the [real Settings AI adapter](docs/development/handoffs/settings-ai-adapter.md): production binding, truthful worker and model state, image-understanding coverage, consent and retry. Reuse the implemented durable Search coordinator.
3. A separate builder can tackle an independent navigation/continuity slice from the roadmap, such as Collections opening the correct tab. Assign one integrator for shared navigation files; freeze shared interfaces before dependent work.
4. Then wire Viewer's whole-image action and qualify an actual pinned-model download, native load, persisted indexing and meaningful search result.

Give each subagent a bounded task, owned files, contracts and acceptance gates. Tell it other agents share the codebase. Use fresh builders, independent review, focused regressions and batched integration checks; serialize Gradle on this shared host. Commit verified logical groups with docs and precise evidence. Read current state before redoing completed work.

## Apply taste skills to Android

Use relevant installed skills such as `imagegen-frontend-mobile`, `design-taste-frontend`, `critique`, `polish` and `optimize`. Apply hierarchy, restraint, motion and performance principles in native Compose. **Ignore inapplicable HTML/JavaScript/CSS, React, web-scaffolding and generic font prescriptions.** Approved pearl/Umber tokens, mocks and lens motion remain authoritative; do not restart design research unnecessarily.

Never equate downloaded with loaded, indexed or useful. Preserve exact model pins, privacy boundaries and originals. Report compile, tests, lint, real-device UX, inference and performance separately; screen presence and passing unit tests do not prove the whole experience.
