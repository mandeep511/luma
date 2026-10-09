# How to write feature docs

One doc per feature or module, in `docs/features/<area>.md`. A developer reads that doc instead of opening many files, and can then extend the feature.

## Rules
- **Short and crisp.** About 120 lines at most (150 for big runtimes). Tables and bullets, no filler or restating code.
- **Genuinely useful.** Every line answers a question someone extending the feature will have.
- **Link, don't repeat.** Point to `docs/spec.md`, `docs/design/*`, `docs/architecture/*` for product and design detail.
- **Current state only.** Present tense. History lives in `docs/decisions.md`.
- **Update it in the same commit** as any change to the feature's behaviour, API, decisions or wiring. A stale doc is a bug.

## Sections (in this order; drop one only if it's truly empty)
1. **What it does:** 2–3 lines.
2. **Entry points:** route, screen, public APIs, with the file each lives in.
3. **How it works:** key types and the data/state flow. A small ASCII diagram if it helps.
4. **Decisions & why:** choice, reason, rejected alternative.
5. **Performance contracts:** what must never recompose or allocate; threading.
6. **How to extend:** recipes ("to add X: touch A, B, C").
7. **Wiring:** DI bindings, manifest entries, build deps, routes.
8. **Gotchas & TODOs.**
9. **Tests:** where they live, what they cover, how to run them.

## Don't
- Paste long code or list every file.
- Explain Kotlin, Compose or Android basics.
- Describe plans as if they were built. Mark them TODO.
