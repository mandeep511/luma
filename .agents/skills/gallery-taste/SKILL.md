---
name: gallery-taste
description: The taste contract for Gallery (app.luma.*), this repository's native Android gallery. Choose and defend specific, non-generic work across Compose UI, UX, motion, features, Room schemas, the search and index pipeline, architecture and docs. Use before any non-trivial build in this repo, and when the owner says "make it tasteful", "ultra polished", "not generic", "production depth", "feels AI", "make it feel expensive", "don't ship MVP", "reuse so we don't drift", or when two options look equally fine and nobody has committed. Web-prototype and HTML rules do not transfer; translate intent into Kotlin/Compose.
metadata:
  version: "4.0"
---

# Gallery taste

## Start with the interaction

For Gallery screens, dense menus, bottom sheets, multi-select, editor tools, gesture
design and visual review, read the [interaction atlas](../../../docs/design/interaction-atlas.md).
Start with real app screens and a working Gallery build. Pick one reference for
the action and another for how the user gets back. Try a version that removes
a step, then test whether it still makes the result and recovery obvious.
Use generated mockups only when explicitly requested. A screenshot can show
placement, but verify gestures, focus, and dismissal in a running app.
Use its [reference board](../../../docs/design/reference-board.md) to study a relevant
transition. Resolve these links from the canonical skill inside the app repository.
When launched in the parent workspace, the documents are in `app/docs/design/`.

1. Write one user intention in their words. Draw the resting state, the moment of
   contact and the result. Add a cancelled or interrupted version. Mark the pixel,
   selection or time that must survive. An agent should be able to predict each tap.
2. Explore two genuinely different structures. Try letting the media itself own the
   command, then try a contextual work surface. A third idea may remove the command.
   Choose by testing reach, preview area, discoverability, reversibility and cost.
   Invent an interaction when it removes work. Supply a visible, accessible route too.
3. Decide which controls stay, which follow the selection, and which wait. Keep one
   dominant decision per layer. A long menu is a sign to reconsider the task structure.
   For each drawer, name its trigger, anchors, scroll owner, escape route, and focus return.
4. Spend contrast deliberately. Explore matte tonal planes, a restrained active mark,
   strong photographic crops and aligned values. Test with busy, white and dark photos.
   Keep the product's tokens and both themes. A dark concept does not mandate dark mode.
5. Prove the sequence on Android. Inspect first touch, mid-drag, reversal, release,
   Back, second use and failure. Verify with a small window, large text and reduced
   motion. Profile any claim of smoothness. Identify unmeasured outcomes explicitly.

When using mobile image generation, vary the structure before refining colour. Generate
separate screens with the same media, count and edit state. Audit model errors against
the actual domain. Do not turn a generated label or invented capability into a requirement.

Taste is not decoration. It is the visible evidence that someone decided.

The opposite of taste is not ugliness. It is **unearned choice** — a screen, a schema, an algorithm
that could belong to any project, made by no one for no one. A dense contact sheet can be tasteful. A
bare white grid can be tasteless. The question is never "is this nice?" It is **"could this be
anything else?"**

This skill is the brief, not the buffing. It runs before the first component, query, migration or
commit message.

---

## Scope

This is the taste contract for **Gallery** — the native Android gallery in this repository
(`app.luma.*`, applicationId `app.luma.gallery`). It governs how work here is chosen and defended.

- **In scope:** Kotlin/Compose screens and the `core/designsystem` tokens behind them, motion, Room
  schemas and migrations, the search/index pipeline, ML surfaces, and `docs/`.
- **Out of scope:** the HTML prototypes in `design/explorations/`. They are reference evidence, never
  deliverables. CSS, JavaScript and breakpoint rules do not transfer — what transfers is intent, and
  the medium is Compose.
- **Subordinate to the contract:** `docs/spec.md` wins every product-contract conflict. This skill
  decides *how to choose*; the spec decides *what ships*. Where they disagree, record the decision and
  amend the spec — don't improvise.

---

## The dial

Three numbers. State them before you build; they are the difference between a decision and a vibe.

| Dial | Range | Meaning |
|---|---|---|
| **VARIANCE** | 1–10 | 1 = strict symmetry · 5 = offset and asymmetric · 9 = editorial chaos |
| **MOTION** | 1–10 | 1 = state changes only · 5 = one orchestrated entrance + feedback · 9 = cinematic |
| **DENSITY** | 1–10 | 1 = gallery air · 5 = daily app · 9 = cockpit, one-pixel rules |

Defaults for a photo gallery: **VARIANCE 5, MOTION 4, DENSITY 7.** The photos are the loud thing;
chrome stays quiet. Override only by naming what the override buys.

Two dial rules:
- **The photos are the highest-contrast element on screen.** If a control competes with a thumbnail
  for attention, the control is wrong.
- **Density is not clutter.** A dense grid is calm when alignment is strict and chrome is thin.

---

## Where Gallery already decided

Do not re-litigate these; build inside them. Each is an owner decision with a home in the repo.

- Two themes ship — light pearl (ivory, dark taupe, restrained bronze, editorial serif titles) and
  Umber night. `docs/design-tokens.md` owns the values.
- Motion is the lens language in `docs/design/motion.md`, not a house style of your choosing.
- Root navigation is All / Folders / Explore plus a separate AI Search circle. Child tasks replace
  the root chrome; they don't stack another bar on top of it.
- Continuity is a contract: date, photo, selection and scroll position survive round trips.
- Gestures never wait for inference. AI results show their source evidence.
- Nearly every behaviour is a setting. When clarity fights chrome, choose the lighter UI and add the
  setting — but indicators stay informative and quiet.
- The benchmark device is a Pixel 9 at 23 000 photos: one-handed, cold, offline, after a kill.
- Performance is taste: a 16 ms budget, update in place, ≤4 Hz text, nothing on the main thread that
  isn't drawing.

---

## What taste means here

Decoded from how this was actually asked for:

> "no MVP framing; production depth, robustness and taste"
> "never fake AI results, progress, masks, boxes or counts"
> "measure, don't assume — and say when you haven't"
> "share capabilities across surfaces so we don't drift"
> "ultra polished, great ergonomics, reuse components"

1. **Specificity.** The choice that could only be made for this product, this screen, this data.
2. **Honesty.** A state tells the truth even when it is "not ready", "unsupported", "unknown".
3. **Selection.** Not more features — the one interaction that implies the rest.
4. **Restraint and boldness.** One place to spend. Everywhere else, quiet. Same decision.
5. **Coherence.** One grammar across motion, copy, naming, errors and code.
6. **Curation.** Every element has an owner and a reason. If you can't say why, it doesn't ship.
7. **Consequence.** It changes something later, or it didn't happen.
8. **Medium-fit.** It works one-handed, cold, offline, at 20 000 items, after a kill.
9. **Craft felt, not announced.** If the technique is visible before the effect, it isn't finished.

Taste is not a genre. It is not dark, minimal, cinematic or expensive. Those are house styles.
**Register is chosen, never defaulted.** The failure is not "too much" or "too little" — it is
**unmotivated**.

---

## Why bad taste happens

| Cause | What it looks like | Antidote |
|---|---|---|
| **Distributional convergence** | Material defaults, purple gradients, three equal cards, copy that could open any settings screen | Name the category's defaults, refuse them explicitly — then refuse your second-favourite, because it is the same reflex in a new coat |
| **The second local maximum** | Told to avoid Inter, you reach for Space Grotesk. Told to avoid purple, you reach for dark glass with neon. | Write your first three instincts. The first two are the average. Use the third |
| **Context vacuum** | Correct and soulless: no addressee, no moment, no constraint | Interrogate one person, one moment, one hand holding one phone |
| **No constraints** | "Make it good" produces the average of good | Constraints that remove options: one-hand reach, 16 ms budget, no modal, offline |
| **No medium** | Beautiful docs; jank on device; the sheet that fights the back gesture | Design the failure path. Use it at 1×. Kill it mid-task |
| **Fear** | Hedged copy, every option equal weight, apologetic errors, a spinner instead of an answer | Take one real position and pay for it |

The core lesson: **the model usually knows more than it expresses by default.** The gap is steering,
context and permission to commit.

---

## Six questions, before any code

1. **Who, exactly?** Not "users". One person: scrolling at 11pm, half-distracted, looking for a
   receipt they need tomorrow. What did they just fail to find? Forgetting to answer this is guessing.
2. **What one feeling in the first two seconds?** Pick one: "this is mine", "that's the one", "this is
   fast", "nothing is hiding". Three feelings is none.
3. **What action follows?** Find, share, tidy, hide, show off. Different action, different layout.
4. **What is the hook?** The thing that earns the next ten seconds. If you can't name it in one
   sentence, there isn't one.
5. **What can be shown instead of described?** Run the translation playbook below.
6. **What would the best version in the world look like?** Not your default. The one that gets
   screenshotted. Describe it in one paragraph before you open the editor.

Write the brief:

```
WHO:        the one person, in the moment they meet this
FEELING:    the single emotion in the first two seconds
ACTION:     what they do next
ONE THING:  the idea the whole piece serves
KILLED:     the two safe directions you rejected, and why
MOMENT:     the thing they describe to a friend
```

Kill the twins. A constraint that doesn't remove options isn't a constraint.

---

## Translation playbook — text to visual

Content wants a shape. Find the shape before the layout.

| Content | Shape |
|---|---|
| A count, progress, coverage | Tabular-figure numeral + steady-width slot. Never a layout-shifting string |
| A status (ready / preparing / unsupported / failed) | Named chip or dot **with words**. Colour is the second signal, never the only one |
| Two states that recur | Segmented control, not a dropdown |
| A sequence, a pipeline, a cause | Horizontal steps or a timeline; number the stages if order matters |
| A comparison | Side-by-side, aligned on the shared axis |
| A long list that is mostly the same | Collapsed rows, filter chips, expand inline |
| Repeated structure with one difference | Show the difference, not the repetition |
| A range or distribution | Sparkline only if it changes a decision; otherwise a sentence |
| A choice with consequences | Name the consequence in the option, not in a toast after |
| A destructive action | Verb + object in the label ("Delete 12 photos"), separated from the safe action |
| Provenance or evidence | Inline, small, beside the claim it supports |
| An empty surface | Teach the first move, and only the first move |

If a paragraph needs three qualifications, it wants to be a table. If a table has one row, it wants to
be a sentence.

---

## Pattern arsenal

Beyond "grid of cards". Match the pattern to the content; don't bend content to a template.

**Openings** — the artifact as hero (one photo, full bleed), an annotated screenshot pointing at the
exact thing, a single verdict line, a stat strip under a hairline.

**Information** — contact sheet, timeline with date rail, year scrubber with a pinned label, status
matrix, evidence wall where each item is rendered *as itself*, three-lane plan (now / next / later),
quoted voice at full size, real table when data is tabular.

**Wayfinding** — sticky context, a scrubber you can feel before you read it, deep-linkable anchors,
continuity of scroll and selection across round trips.

**Progressive disclosure** — anchored sheet (not full-screen modal), inline expansion, margin notes,
one disclosure at a time.

**Material** — 1px hairlines between dense rows, a single radial halo behind one element, inset rather
than outer shadow on dark, 1–3 % grain on fixed elements only.

Gallery-native patterns worth owning: the **date rail that feels like a film sprocket**, the **batch
tray that counts down to zero**, the **viewer that settles rather than snaps**, the **locked folder
that behaves like a place with a door**.

---

## Hard rules

**1. Specificity over generality.** Every name, number and string must be true only here. If you can
swap the noun and the sentence still works, the sentence isn't doing its job.

**2. Honesty is a feature.** Never fake progress, results, counts, masks, boxes or readiness. A
determinate bar must be determinate; an indeterminate one must admit it. `Preparing`, `Unsupported`,
`Not measured` beat a confident lie.

**3. One owner per system.** One component owns the date rail. One function owns the space identity.
One surface owns the gesture. Two implementations is a bug with good manners.

**4. Evidence over adjectives.** Say `MEASURED`, `DOCUMENTED`, `INFERRED`, `UNMEASURED`. A number
without an instrument and a stage is not a finding. "Fast" is not a claim.

**5. States are content.** Default, pressed, focused, disabled, loading, error, empty, unsupported —
designed with the same care as the hero. Missing states are where products feel broken.

**6. Contrast and rhythm.** Never three of the same in a row. Three identical cards flatten into a
grid; three animations flatten into wallpaper; three dialogs flatten into a nag.

**7. Restraint where it counts, boldness where it matters.** One bold move per piece. If everything is
bold there is nowhere to look.

**8. One deliberate wrong thing.** One element that shouldn't work and does. Load-bearing, not quirky.
One. Two is a gimmick.

**9. The medium is part of the taste.** A grid that janks is in bad taste even if beautiful. A
migration that loses 1 052 rows is in bad taste even if the schema is elegant. Design the skip, the
wrong order, the killed process, the huge library, the empty library, offline.

**10. Craft is felt, not announced.** No badge saying the animation is smooth. No tooltip explaining
the gesture. The goal is not to be noticed; it is to be un-imaginable otherwise.

---

## Anti-patterns

| Anti-pattern | The tell | The fix |
|---|---|---|
| **Generic AI app** | Platform default surfaces, one purple accent, three equal cards, "Elevate your memories" | Name the defaults, refuse them, replace the abstraction with a noun only this product has |
| **Second local maximum** | All the banned things replaced by their trendier cousins | Write three directions; take the third |
| **Fake capability** | A live-looking control that does nothing; a percentage that never moves | Remove it, or make it honest about what is missing |
| **MVP framing** | "v1", "for now", TODO as design | Ship the real thing smaller, or record the absence as absence |
| **Spinner as an answer** | An indefinite ring where the system knows it failed | Bounded phases, terminal states, a calm line saying what happened |
| **Feature instead of idea** | A locked folder that is a list with a padlock | A place with its own physics, door and gestures |
| **Symmetry by default** | Everything centred, equal padding, equal weight | One asymmetry with a reason; one primary action |
| **Copy explaining copy** | "Tap here to select a photo to move to the locked folder" | "Move to Locked" — the verb is the interface |
| **Duplicate implementation** | Two prefetch helpers, two date rails, two selection models | Keep one, delete the other, say why |
| **Evidence theatre** | A benchmark with no instrument, a "PASS" with no gate | Label instrument and stage, or delete the row |
| **Silent degradation** | A fallback that quietly changes the vector space | Fail visibly, tag the artifact, refuse to mix |
| **Motion as wallpaper** | Everything fades and scales on entry | Motion for state change, plus one entrance |
| **Nested containers** | Cards inside cards inside a sheet | Space, hairlines and alignment instead |
| **Gradient text, neon glow, glass filler** | The trained reflex | One accent, real depth, hairline borders |

Android-specific tells: a full-screen modal for a secondary action; a FAB floating over a grid that
needs the screen; a snackbar that covers the last row; `h-screen` thinking (insets ignored);
destructive buttons under the thumb; back-gesture conflicts; refresh spinners where a skeleton belongs;
sub-48 dp touch targets; colour-only status; haptics on everything.

---

## Domains

### UI and UX
- One primary action per screen. If two compete, one is navigation.
- Hierarchy by weight, scale and space — not by adding more.
- Two type families. Scale steps ≥1.25. One accent, and it means something.
- Spacing is rhythm: tight groups, generous separation. Uniform padding reads as "no decisions".
- Reachability is taste: destructive actions away from the resting thumb; confirm where the thumb is.
- The squint test decides: blur it. Primary, secondary and groupings must survive.
- Exactly one second-read moment: a detail that rewards a second look and could only exist here.

### Motion
- Motion communicates origin and destination, or it is latency in a costume.
- One signature transition; everything else 120–200 ms and forgettable on purpose.
- Only transform and opacity. Never layout properties. Interruptible, reversible, correct when the
  target disappears mid-flight.
- Nothing animates the user didn't cause, except one entrance.
- Reduced-motion is a first-class path, not a switch you forget.

### Features
- State the user's verb before the feature's noun.
- Parity is the feature: if you can search, share, edit, delete and multi-select in the main grid, you
  can do it in the new surface. Half-parity looks finished.
- Entry points are part of the feature. One menu on one screen barely exists.
- Design the exit before the entrance: taking something out, undoing, cancelling, losing the phone.
- Destructive actions are reversible or ask once, with the consequence named.
- No dead controls. Disabled explains itself or isn't there.

### Code
- Named for the domain, not the pattern. `SpaceGate`, not `ManagerImpl`.
- One obvious way to do the common thing.
- Boundaries carry invariants in the type: if a list must be one, the signature says so.
- Errors are named outcomes. `Throttled` and `RuntimeError` are different products.
- Comments explain *why*, only when surprising. A comment restating code is noise.
- No opportunistic refactors inside a fix. Note it, don't smuggle it.

### Algorithms and data
- Name the complexity before choosing. 23 000-item exact scan: fine. Per-keystroke scan: not.
- Correctness, then bound, then constant. A fast wrong index is the most expensive thing you can build.
- Prefer the boring structure: bitmaps, sorted arrays, one index per space.
- Every cache has an owner, a key, an invalidation and a size.
- Degrade in named steps, never silently: exact → fuzzy → semantic → unavailable.
- Tie-break is contract. Stable ordering is a feature.

### Architecture
- Choose the seam that makes a class of bugs impossible: one space identity removes mixed corpora; one
  residency owner removes two-engine races.
- State invariants where they can be tested, and give each a test that fails if broken.
- Data outlives code: version, migrate, keep the old path explicit.
- Reversibility is architecture: an undo that writes nothing beats a feature.
- Every async boundary names what it owns: cancellation, retry, backoff, terminal state.

### Docs
- One authoritative table per subject; everything else links.
- Reading order beats completeness: state, config, what already failed.
- Label every claim; keep retractions, or the wrong claim gets made again.
- Delete how you felt. Keep what would change someone's mind.
- If a doc is longer than the decision it supports, cut the doc.

### Performance
- Frame time is a product decision. 16 ms is the budget; jank is a bug, not a trade-off.
- Update in place; never rebuild a container because a number changed.
- Measure on device, on the shipped build type, with the library size you expect.
- Cold start is part of the design. A 24-second first interaction is a design problem.
- Battery and heat are UX. A feature that cooks the phone is not fast.

---

## Feature parity interview

Before shipping a feature that touches more than one surface, answer these eight questions in
the same file as the work. They are the difference between a feature that looks finished alone
and one that belongs to the product:

1. Who is the one person, and what did they just fail to do?
2. What one feeling lands in the first two seconds?
3. What action follows, and where is its control on this surface?
4. What is the hook — the one thing that earns the next ten seconds?
5. Which existing surface already owns each fact (identity, count, cover, selection, motion)?
   If the answer is "this new one", say why the old owner is wrong.
6. What states does the happy path hide — not indexed, not ready, empty, error, reduced motion,
   screen reader, killed process?
7. What is the reversible exit at every step?
8. What is the one moment someone retells?

A second copy of a repository, count, cover resolver or selection model is a boundary smell.
Keep the first entry point where the user already is, and design the exit before the entrance.
Worked example: [holistic feature parity](../development/holistic-feature-parity.md).

## The rubric

Score 1, 3 or 5. No 2s or 4s — force a judgement.

| # | Dimension | 1 | 3 | 5 |
|---|---|---|---|---|
| 1 | **Specificity** | Any app | Recognisable, details swappable | Only this product, this screen, this moment |
| 2 | **Intent** | Can't say what it's for | Clear function, fuzzy point | One sentence, every choice serves it |
| 3 | **Honesty** | Fakes state or capability | Mostly truthful, hedged | Tells the truth including bad news, calmly |
| 4 | **Restraint** | Everything at once | Some trimming | Nothing removable without loss |
| 5 | **Boldness** | Safe | One mild risk | One move you would defend in a room |
| 6 | **Coherence** | Parts fight | Consistent surface | One grammar across motion, copy, code, errors |
| 7 | **Rhythm** | Monotone | Some variation | Deliberate loud/quiet, dense/sparse |
| 8 | **Medium-fit** | Happy path only | Real data | One-handed, cold, offline, 20 000 items, after a kill |
| 9 | **Consequence** | Changes nothing | Local effect | Changes a later state, habit or memory |
| 10 | **Memorability** | Forgotten | Pleasant, forgettable | Described to someone else unprompted |

**Pass bar: 38/50, no 1s, and at least one 5 in Specificity, Honesty or Memorability.**

A 42 with one unmistakable 5 beats a 46 without one. A 40 with no 5s in those three is *competent* —
the exact thing this skill exists to prevent.

---

## Verification before you call it done

- **Squint** — primary, secondary, groupings survive blur. If not, hierarchy is decoration.
- **First two seconds** — open it cold. Does the stated feeling land?
- **Scenario walk** — the skimmer, the searcher, the forwarder, the skeptic, the returner. Serve three.
- **Anti-pattern scan** — read the table above against your own work, not someone else's.
- **Reduced motion** — does anything break or vanish?
- **Vocabulary** — does it sound like a person here, or like neutral AI-speak ("elevate", "seamless")?
- **Removal** — delete your last addition. If nothing is lost, it was decoration.

---

## Quote-back test

1. **Would they describe a moment?** "There's this bit where…" and the listener leans in.
2. **Would the retelling survive without you?** If they need you present to make it sound good, the work
   isn't carrying itself.
3. **Would they miss it if it were gone?** Not notice — miss.

Three yes: ship. One or two: find the centre and sharpen it. None: there is no centre. Back to the
brief.

---

## Agent loop

**Plan.** Write the brief. Kill the twins. Say the lane and the dial out loud. Don't open the editor
until the moment has a name.

**Draft the centre first.** The beat you would put in the trailer: the gesture, the sheet, the state
that finally tells the truth. Build outward. Keep a cut list in the same file; deletion is drafting.

**Review by changing the medium.** Use it one-handed, at 1×, cold, with a real library, with the screen
reader, after force-stopping mid-action.

**Self-critique.** "What is this pretending to be?" and "Where did I explain instead of show?" Fix the
second first — usually the cheapest, largest gain.

**Iterate once.** Fix only the lowest dimension. Re-score. Two passes with nothing moving means done,
or wrong target.

**Stop when:** the bar is met; the next change is lateral; every note is about a 5; or removing your
last addition wouldn't hurt.

---

## Rationalizations to reject

- *"It's just a placeholder."* Placeholders ship.
- *"We'll polish later."* Polish cannot fix a direction; it only makes a wrong direction shine.
- *"The tech is impressive, so the moment doesn't need to be."* Nobody retells a stack. They retell the
  gesture, the line, the state that finally told the truth.
- *"They won't notice."* They notice absence first — that is why unfinished things feel wrong before you
  can name why.
- *"It's generic because it's a platform component."* Then say so, and spend the taste where the
  platform doesn't reach.
- *"More is safer."* More is the average. The average is what you were hired to avoid.
- *"It works on my machine."* Then it doesn't work.

---

## When to break these rules

Defaults, not laws. Break one when you can name what the break buys and what it costs. The tasteful move
is sometimes the symmetric grid, the explained line, the loud screen after three quiet ones. What is
never acceptable is breaking a rule because you didn't notice it.

The test: *"If someone asked why this is like this, do I have an answer that isn't 'it just is'?"*

---

## References

Repo, authoritative and in order:
- `docs/spec.md` — product, design and engineering contract; wins conflicts.
- `docs/design-system.md`, `docs/design-tokens.md` — semantic tokens, two type families, both themes.
- `docs/design/motion.md` — the lens language.
- `docs/quality-standard.md` — craftsmanship standard and the verification loop.
- `docs/screen-specs/` — per-screen contracts. `docs/features/` — per-feature how-it-works docs.
- `docs/development/holistic-feature-parity.md` — the worked parity example.
- `docs/decisions.md` — rationale for decisions already taken.
- Evidence discipline: `docs/research/embedding-acceleration/` (state → config → failures).

Priors this inherits. None outrank the contract, none ship with this repo:
- `design-deeper` — reader interrogation, translation playbook, pattern arsenal, multi-scenario test.
- `design-taste-frontend` — variance/motion/density dials, state completeness, AI tells.
- Anthropic, *Improving frontend design through Skills* — distributional convergence, prompt at the
  right altitude, the second local maximum, skills as organisational knowledge.
- The AfterHours narrative case that Gallery's v1 paraphrased and v2 replaced.

---

## History

- **v4.0** (Dec 2026) — Interaction-first exploration, popup and editor decisions,
  visual evidence, interruption checks and valid skill metadata.

- **v3.0** (Nov 2026) — renamed `taste` → `gallery-taste` and scoped to Gallery. Added Scope and
  "Where Gallery already decided"; made the repo contract and token docs the authority; dropped the
  inapplicable web-layout rule and the external file path this used to inherit from.
- **v2.0** — rewritten; dial defaults 5 / 4 / 7; eight-question feature-parity interview added.
- **v1.x** — first version, paraphrased from the AfterHours narrator case.
