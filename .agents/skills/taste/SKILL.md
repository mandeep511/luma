---
name: taste
description: Choose and defend tasteful, specific, non-generic directions in UI, UX, features, code, algorithms, architecture, docs and product copy. Use when the user says "make it tasteful", "ultra polished", "not generic", "don't ship MVP", "production depth", "nothing should feel AI", "make it feel expensive", "reuse so we don't drift", or when the work is competent but forgettable, when two options look equally fine, or when a decision needs an owner.
version: "1.1"
---

# Taste

Taste is not decoration. It is the visible evidence that someone decided.

The opposite of taste is not ugliness. It is **unearned choice** — a screen, a commit, an API or an
algorithm that could belong to any project, made by no one in particular, for no one in particular.
A dense instrument panel can be tasteful. A bare white grid can be tasteless. The question is never
"is this nice?" It is **"could this be anything else?"**

This skill is about choosing and defending a direction, not sanding one. It applies before the first
component, the first schema, the first commit message.

---

## What taste means here

Decoded from how this project was actually asked for:

> "no MVP framing; production depth, robustness and taste"
> "never fake AI results, progress, masks, text boxes or counts"
> "measure, don't assume — and say when you haven't"
> "share capabilities across surfaces so we don't drift"
> "ultra polished, great ergonomics, reuse components"

That is nine things:

1. **Specificity.** The choice that could only be made for this product, this screen, this data.
2. **Honesty.** A state tells the truth even when the truth is "not ready", "unsupported", "unknown".
3. **Selection.** Not more features — the one interaction that implies the rest.
4. **Restraint and boldness.** One place to spend. Everywhere else, quiet. Same decision.
5. **Coherence.** One grammar across motion, copy, naming, error handling and code structure.
6. **Curation.** Every element has an owner and a reason. If you can't say why it exists, it doesn't.
7. **Consequence.** It changes something later, or it didn't happen. A setting nobody reads is content.
8. **Medium-fit.** It works on a 6-inch screen, on a cold phone, at 40 % battery, offline, one-handed.
9. **Craft felt, not announced.** If the technique is visible before the effect, it isn't finished.

Taste is not a genre. It is not dark, minimal, cinematic or expensive. Those are house styles.
**Register is chosen, never defaulted.** The failure is not "too much" or "too little" — it is
**unmotivated**.

---

## Why bad taste happens

Bad taste is a systems problem before it is a skill problem.

| Cause | What it looks like | Antidote |
|---|---|---|
| **Distributional convergence** | The statistical centre: Material default surfaces, generic "AI" purple gradients, three identical cards, copy that could open any app's settings | Name the category's defaults and refuse them explicitly. Then refuse your second-favourite, because it is the same reflex in a new coat |
| **Context vacuum** | Correct but soulless: no addressee, no moment, no constraint | Interrogate one person, one moment, one phone. Write it in the brief |
| **No constraints** | "Make it good" produces the average of good | Impose constraints that remove options: one-hand reach, 90 ms frame budget, no modal, offline-first |
| **No medium** | Beautiful docs, unusable runtime — the sheet that janks, the empty state that blames the user | Design the failure path. Use it at 1×. Kill the app mid-task and see what it says |
| **Fear** | Hedged copy, every option equal weight, apologetic errors, a spinner instead of an answer | Take one real position and pay for it. Cut the hedge |
| **One local maximum to the next** | Told not to use `MaterialTheme` defaults, you reach for the second-most-common custom theme | Write your first three instincts. The first two are the average. Use the third |
| **Feature instead of idea** | A locked folder that is a list of files with a padlock icon | A locked folder that feels like a place you go, with its own physics |

The underlying lesson: **the model usually knows more than it expresses by default.** The gap is not
ability — it is steering, context, and permission to commit. This skill is how the steering is reused.

---

## The brief

Write this before you make anything. Six lines. If a line is empty, you are not ready.

```
AUDIENCE:   the one person, in the moment they meet this
PROMISE:    what they should feel or know in the first 10 seconds
ONE THING:  the single idea the whole piece serves
LANE:       the dominant register + the shadow that complicates it
KILLED:     the two safe directions you rejected, and why
MOMENT:     the thing they will describe to a friend
```

Two rules:

- **Kill the twins.** Your first two ideas are the population average in different clothes. Write
  them down so you can see them, then reject them. Commit to the third — or defend the first against it.
- **The constraint must hurt.** "High quality" is not a constraint. "One-hand reach, 60 fps on a
  three-year-old phone, no blocking dialog, works offline" is.

The lane is a **dominant register plus a shadow** that complicates it. A precise instrument with one
warm human detail. An editorial gallery with one utilitarian bulk-action bar. The shadow stops the
dominant from becoming a caricature.

---

## The process

Seven steps. Each has an output. Skipping one is why the next produces generic work.

### 1. Interrogate the moment, not "the audience"

Not "users". One person: scrolling their library at 11pm, half-distracted, looking for a receipt they
need tomorrow. What did they just fail to find? How much battery? Did they just come from another app?

**Output:** "This is for ___, at ___, when they want ___."

### 2. Name the one thing

*"This is about ___."* Not the feature — the human idea. "This is about finding the photo before you
lose the argument." If it takes two sentences, you have two pieces; pick one.

**Output:** one sentence at the top of the file. It does not drift.

### 3. Choose the lane, kill the twins

Three directions. The first two are the average. Kill them. Choose the third, or sharpen the first
until it can survive the third. Then pick the shadow:

| Domain | Dominant | Shadow |
|---|---|---|
| Gallery grid | fast and quiet | one moment of deliberate slowness (the viewer settling) |
| Search | instrument-like precision | one human evidence line ("because the text says…") |
| Settings | editorial calm | one utilitarian table where density is the kindness |
| Motion | restrained | one signature transition you would defend in a room |
| Code | boring and obvious | one place of genuine cleverness, heavily commented |
| Architecture | conventional layering | one unconventional seam that removes a whole class of bugs |

**Output:** the lane plus a literal kill list. "Not the card grid. Not the carousel. The contact sheet."

### 4. Set constraints and references

Two references you are aiming at, one anti-reference you are refusing, three constraints that remove
options. References must be specific enough to argue with — not "Apple-like", but "iOS Photos'
year scrubber: you can feel the date before you read it". The anti-reference is more useful: it names
what failure looks like.

**Output:** a short block. A constraint that doesn't hurt is decoration.

### 5. Draft the moment, not the asset

Build the beat you would put in the trailer: the long-press that turns a photo into a subject, the
sheet that appears at the thumb rather than the screen edge, the 12 ms scroll that makes a grid feel
infinite. Build outward from it. Moments are designed, not discovered at the end.

**Output:** the centre, in the medium's own language — a component tree, a state machine, a schema,
a gesture.

### 6. Cut, then add one contrast

Remove until it breaks, then put back exactly one thing. Then add contrast: a plain label after a
florid title, a hard cut after a long ease, a dense table in a calm page, a silence after three
confirmations. Contrast is how people know what to feel without being told.

**Output:** a shorter version with a pulse.

### 7. Test in the medium, then score

Use it one-handed. Use it cold. Use it with 20 000 items. Kill the process mid-action. Turn on
screen-reader labels. Read the copy aloud. Watch it at 1× with someone who wasn't in the room. Then
score the rubric and fix only the lowest dimension.

**Output:** a score and one named fix.

---

## Hard rules

**1. Specificity over generality.**
Every name, number and string must be true only here. If you can swap the noun and the sentence still
works, the sentence is not doing its job. `"Preparing visual search"` beats `"Loading…"`.

**2. Honesty is a feature.**
Never fake progress, results, counts, masks, boxes or readiness. A determinate bar must be
determinate; an indeterminate one must admit it. `Preparing`, `Unsupported`, `Not measured` are
better product than a confident lie, and better engineering than a swallowed exception.

**3. One owner per system.**
One component owns the date rail. One function owns the space identity. One surface owns the gesture.
Shared ownership is how drift and softlocks are born. If two places implement the same behaviour,
one of them is a future bug.

**4. Evidence over adjectives.**
Say `MEASURED`, `DOCUMENTED`, `INFERRED` or `UNMEASURED`. A number without an instrument and a stage
is not a finding. "Fast" is not a claim.

**5. Subtext over exposition.**
If the UI has to explain itself twice, the first explanation was a design failure. If a comment says
what the code says, delete the comment. If a doc restates the config, link to the config.

**6. Contrast and rhythm.**
Alternate loud and quiet, dense and sparse, fast and slow. Never three of the same in a row: three
identical cards flatten into a grid, three animations flatten into wallpaper, three dialogs flatten
into a nag.

**7. Restraint where it counts, boldness where it matters.**
One bold move per piece. Everything else supports it. If everything is bold there is nowhere to look.

**8. One deliberate wrong thing.**
Every tasteful piece has one element that shouldn't work and does: a 300 ms settle in an otherwise
instant app, a monospace number in an editorial layout, a single handwritten mark in a clean grid. It
must be load-bearing. One. Two is a gimmick.

**9. The medium is part of the taste.**
A grid that janks is in bad taste even if it is beautiful. A migration that loses 1 052 vectors is in
bad taste even if the schema is elegant. Design the skip, the wrong order, the killed process, the
enormous library, the empty library, the offline case.

**10. Craft is felt, not announced.**
No "AI-powered". No badge saying the animation is smooth. No tooltip explaining the gesture. The goal
is not for them to notice the work; it is for them to be unable to imagine it otherwise.

---

## Anti-patterns

| Anti-pattern | The tell | The fix |
|---|---|---|
| **Generic AI app** | Material defaults, purple gradient, three equal cards, "Elevate your memories" | Name the defaults, refuse them, and replace the abstraction with a noun only this product has |
| **Fake capability** | A control that looks live and does nothing; a percentage that doesn't move | Remove it, or make it honest and say what is missing |
| **MVP framing** | "v1", "for now", "temporary", TODO as a design | Ship the real thing smaller, or write the absence down as absence |
| **Spinner as an answer** | An indefinite ring where the system knows it failed | Bounded phases, terminal states, a calm line that says what happened |
| **Feature instead of idea** | A locked folder that is a list with a padlock | A place with its own physics, entry points and gestures |
| **Symmetry by default** | Everything centred, equal padding, equal weight | One asymmetry with a reason; one primary action |
| **Copy explaining the copy** | "Tap here to select a photo to move to the locked folder" | "Move to Locked" — the verb is the interface |
| **Duplicate implementation** | Two prefetch helpers, two date rails, two selection models | Keep one, delete the other, say why |
| **Evidence theatre** | A benchmark table with no instrument, a "PASS" with no gate | Label the instrument and the stage, or delete the row |
| **Silent degradation** | An encoder fallback that changes the vector space | Fail visibly, or tag the artefact and refuse to mix |
| **Motion as wallpaper** | Everything fades and scales on entry | Motion only for state change, plus one orchestrated entrance |
| **Explaining the joke** | A tooltip that narrates the animation | Cut it |

---

## Domain sections

### UI and UX

**Taste question:** Where does the eye go first, and is that the right place?

- One primary action per screen. If two compete, one is navigation.
- Hierarchy by weight, scale and colour — not by adding more. Control attention with contrast.
- Two type families. Real scale steps (≥1.25). One accent, and it means something.
- Spacing is rhythm: tight groups, generous separation. Uniform padding reads as "no decision was made".
- Motion only for state change or one orchestrated entrance. Never animate layout properties.
- Empty, loading, error, unsupported and success are **content**. Design them with the same care as
  the hero.
- Reachability is taste: the destructive action is not where the thumb rests; the confirm is.
- Copy is UI. "Submit" means the interface already failed once.
- Exactly one second-read moment: a detail that rewards a second look and could only exist here.

**Failure mode:** icon + heading + body, three times, with a gradient button.

### Features

**Taste question:** What does this let someone do that they couldn't, and what did it cost them?

- State the user's verb before the feature's noun: "get a photo out of the app without it being
  visible to anyone holding the phone" — not "vault module".
- Parity is the feature: if you can search, share, edit, delete and multi-select in the main grid, you
  can do it in the new surface. Half-parity is a trap that looks finished.
- Entry points are part of the feature. If it exists in one menu on one screen, it barely exists.
- Design the exit before the entrance: taking something out, undoing, cancelling, losing the device.
- Every destructive action is reversible or asks once, clearly, with the consequence named.
- No dead controls. A disabled control explains itself or isn't there.

**Failure mode:** a new screen that reimplements the grid, the selection model and the viewer, badly.

### Code

**Taste question:** Would a good engineer reading this at 2am trust it?

- Named for the domain, not the pattern. `SpaceGate`, not `ManagerImpl`.
- One obvious way to do the common thing. Two ways is a bug with good manners.
- Boundaries carry invariants: if a list must be size one, the type says so, not a comment.
- Errors are named outcomes, not strings. `Throttled` and `RuntimeError` are different products.
- Comments explain *why*, and only when the why is surprising. A comment restating the code is noise.
- No opportunistic refactors inside a fix. Note it, don't smuggle it.
- Every claim in a commit message survives review. If you are unsure, write "unverified".

**Failure mode:** three layers of indirection that each say "see other file".

### Algorithms and data

**Taste question:** What is the shape of the problem, and does the code admit it?

- Name the complexity before choosing. A 23 000-item exact scan is fine; a per-keystroke scan is not.
- Correctness first, then the bound, then the constant. A fast wrong index is the most expensive thing
  you can build.
- Prefer the boring structure. Bitmaps, sorted arrays, one index per space.
- Every cache has an owner, a key, an invalidation and a size. Otherwise it is a leak with a name.
- Degrade in named steps, never silently: exact → fuzzy → semantic → unavailable.
- A tie-break is part of the contract. Stable ordering is a feature, not an implementation detail.

**Failure mode:** "it's fast enough" measured on ten items.

### Architecture

**Taste question:** What does this make impossible?

- Choose the seam that removes a class of bugs: one space identity removes mixed corpora; one
  residency owner removes two-engine races.
- State invariants where they can be tested, and give each one a test that fails if broken.
- Data outlives code. Version it, migrate it, and make the old path explicit.
- Reversibility is architecture: an undo that writes nothing is worth more than a feature.
- Fewer mechanisms, more committed. One scheduler with clear priorities beats four with unclear ones.
- Every async boundary names what it owns: cancellation, retry, backoff, terminal state.

**Failure mode:** a diagram nobody can map to a file.

### Docs

**Taste question:** What decision does this let someone make?

- One authoritative table per subject. Everything else links to it.
- Reading order beats completeness. A reviewer needs state, config, and what already failed — in that
  order.
- Label the status of every claim. Keep retractions; a deleted wrong claim gets made again.
- Delete narrative of how you felt. Keep the evidence that would change someone's mind.
- If a doc is longer than the decision it supports, cut the doc.

**Failure mode:** seven same-day files, each slightly right.

### Motion

**Taste question:** What changed, and does the motion say exactly that?

- Motion communicates origin and destination. If it communicates nothing, it is latency with a costume.
- One signature transition per product. Everything else is 120–200 ms and forgettable on purpose.
- Nothing animates that the user didn't cause, except one entrance.
- Interruptible, reversible, and correct when the target disappears mid-flight.
- Never block input for an animation. The gesture wins.

**Failure mode:** every list item fades up 12 px, forever.

### Performance

**Taste question:** What does the user feel, in milliseconds?

- Frame time is a product decision. 16 ms is the budget; jank is a bug, not a trade-off.
- Update in place. Never rebuild a container because a number changed.
- Measure on the device, on the build type you ship, with the library size you expect.
- A cold start is part of the design. If the first interaction is a 24-second model load, that is a
  design problem, not a launch-time problem.
- Battery and heat are UX. A feature that cooks the phone is not fast.

**Failure mode:** benchmarks on a benchmark build with ten items.

---

## The rubric

Score 1, 3 or 5. No 2s or 4s — force a judgement.

| # | Dimension | 1 | 3 | 5 |
|---|---|---|---|---|
| 1 | **Specificity** | Could belong to any app | Recognisable, details swappable | Could only be this product, this screen, this moment |
| 2 | **Intent** | Can't say what it's for | Clear function, fuzzy point | One sentence, every choice serves it |
| 3 | **Honesty** | Fakes state or capability | Mostly truthful, hedged | Tells the truth including the bad news, calmly |
| 4 | **Restraint** | Everything at once | Some trimming | Nothing left to remove without loss |
| 5 | **Boldness** | Safe | One mild risk | One move you would defend in a room |
| 6 | **Coherence** | Parts fight each other | Consistent surface | One grammar across motion, copy, code and errors |
| 7 | **Rhythm** | Monotone | Some variation | Deliberate loud/quiet, dense/sparse, fast/slow |
| 8 | **Medium-fit** | Works only in the happy path | Works with real data | Works one-handed, cold, offline, at 20 000 items, after a kill |
| 9 | **Consequence** | Changes nothing | Local effect | Changes a later state, a habit, or a memory |
| 10 | **Memorability** | Forgotten immediately | Pleasant, forgettable | Described to someone else unprompted |

**Pass bar: 38/50, no 1s, and at least one 5 in Specificity, Honesty or Memorability.**

That clause matters. A 42 with one unmistakable 5 beats a 46 without one. A 40 with no 5s in those
three is *competent* — the exact thing this skill exists to prevent.

---

## The quote-back test

Answer as the person using it, not as the author:

1. **Would they describe a moment?** Not a feature — "there's this bit where…" and the listener leans in.
2. **Would the retelling survive without your explanation?** If they need you present to make it sound
   good, the work isn't carrying itself.
3. **Would they miss it if it were gone?** Not "notice" — miss.

Three yes: ship. One or two: find the centre and sharpen it. None: there is no centre. Go back to step 2.

---

## Agent loop

**Planning.** Write the brief. Kill the twins. Say the lane out loud. Do not open the editor until
"the moment they'll describe" has an answer.

**Drafting.** Build the centre first. Keep a cut list in the same file; deletion is drafting, not a
later phase.

**Reviewing.** Change the medium: use it one-handed, read it aloud, watch it at 1×, kill the process,
turn on the screen reader, scroll it with 20 000 items. Score honestly, including the dimensions you
are proud of.

**Self-critique.** Ask: *"What is this pretending to be?"* and *"Where did I explain instead of show?"*
Fix the second first — usually the cheapest, largest gain.

**Iterating.** Fix only the lowest dimension. One pass. Re-score. Two passes with nothing moving means
you are done, or fixing the wrong thing.

**Stopping.**
- The pass bar is met.
- The next change is lateral — equal quality, different taste.
- Every remaining note is about a dimension already scoring 5.
- Removing your last addition wouldn't hurt.

The last is the most reliable. If the thing you just added can be removed without loss, it was decoration.

---

## Rationalizations to reject

- *"It's just a placeholder."* Placeholders ship. The placeholder is the design until replaced.
- *"We'll polish later."* Polish cannot fix a direction; it only makes a wrong direction shine.
- *"The tech is impressive, so the moment doesn't need to be."* Nobody retells a stack. They retell the
  gesture, the line, the state that finally told them the truth.
- *"The user won't notice."* They notice absence first — that is why the unfinished thing feels wrong
  before you can name why.
- *"It's generic because it's a platform component."* Then say so, and spend the taste on the one place
  the platform doesn't reach.
- *"More is safer."* More is the average. The average is the thing you were hired to avoid.
- *"It works on my machine."* Then it doesn't work.

---

## When to break these rules

These are defaults, not laws. Break one when you can name what the break buys and what it costs. The
tasteful move is sometimes the symmetric grid, the explained line, the loud screen after three quiet
ones. What is never acceptable is breaking a rule because you didn't notice it.

The test: *"If someone asked why this is like this, do I have an answer that isn't 'it just is'?"*

---

## References

- `.agents/skills/taste` (Beep/House Party) — the narrative and demo sections this version inherits.
- `docs/spec.md`, `docs/design-system.md`, `docs/design/motion.md` — the product contract this skill
  must serve, not replace.
- `docs/research/embedding-acceleration/` — the evidence discipline the Honesty and Evidence rules
  came from.
- Global design skills for execution once the direction is set: `design-deeper`, `impeccable`,
  `critique`, `polish`.
