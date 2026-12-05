# Responsive navigation and bounded image work

**Goal:** Immediate interaction response, deliberate thumbnail arrival, reusable page data, and less repeated work within existing memory budgets.

**Architecture:** Keep navigation independent of catalog/decode completion. Use FIFO admission for the current visible image queue, preserve speculative lane cancellation and reserved capacity, and develop fresh pixels in the draw phase. Cache browse state, never completed/discarded task controllers. Finish admitted catalog refreshes and conflate subsequent changes instead of continually canceling them.

**Stack:** Existing Kotlin, Compose, Room 3 and bounded thumbnail pipeline; no new dependencies.

**Contract:** Latest owner request, `docs/spec.md`, `docs/quality-standard.md`, native taste 5 / 4 / 7. The intent is “this responds immediately”; photos remain the strongest element. Avoid full-page loading gates, artificial per-photo stagger delays, bigger caches, and eager whole-library preprocessing.

- [ ] `LaneScheduler`: visible FIFO, speculative LIFO; test cold admission order, reserved capacity, cancellation during a fling, coalescing and promotion.
- [ ] `Thumbnails`: cached pixels immediate; fresh decode develops draw-only; reduced-motion, reused bindings and canceled publishers correct. No pixel copies or extra bitmap cache.
- [ ] Navigation: replace width-dependent spring tail with a bounded 180ms page transition; keep roots immediate and photo transitions independent. Exclude outfit builder tasks from browse cache; test fresh controller after discard/pop.
- [ ] Viewer: hide a source only after real pixels draw, one opening-page motion owner through prepends, remove per-frame diagnostic allocations. No decode-dependent artificial opening hold.
- [ ] Folder details: source switches never compare against the previous folder; one admitted read plus one trailing refresh; stop speculative work when hidden while retaining useful rows.
- [ ] Verify in one serialized Gradle batch, obtain independent review, then build a source-identified APK. Use physical frame/CPU/memory evidence for performance claims; host tests prove ordering and work bounds only.

Existing Google Photos resource research establishes tiered previews and fade direction, not a claimed universal thumbnail reveal order. Our admission/reveal policy is a Gallery decision. Android phase guidance: https://developer.android.com/develop/ui/compose/performance/phases .
