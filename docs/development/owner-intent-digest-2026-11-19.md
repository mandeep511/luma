# Owner intent digest — 18–19 November 2026 session

Raw input for the intent audit update ("the dreaming exercise, again"). Every quote below is the
owner's own wording from this conversation, spelling preserved, in conversational order. The
auditor integrates these into `docs/development/user-intent-audit.md` (continuing its U-numbers)
and classifies current / superseded / historical. Nothing below is paraphrase; the notes after each
group are interpretation, clearly separated.

---

## 1. Consolidation instinct (the session's opening)

> Gather together all the things, and apply all the fixes, and updates, and upgrades, since last
> update to apk our indexing have not moved an inch

> after that gather all the things from the features we're working on and bugs we're fixing pov,
> the AI stuff, the locked folder stuff, etc.

**Interpretation.** The owner's recurring meta-direction: one build, everything applied, and a
living gathered view of what is in flight. This produced the wave consolidation, then the move of
integration onto `main` (his later explicit instruction), and the `open-work.md` queue discipline.

## 2. The cutout experience — the breeze vision (product direction, still open)

> also cutouts are not working, it's showing cutout cancled, and i did not see the brzze animation
> plus outline animation, well the cutout itself didn't work so i guess, but when i long press and
> cutout is being processed i need a brezze animation from bottom to top or from my finger to
> spered circular plus the whole image is taken over by a overlay while it's processing.

> And I have perfect reference for you, when pixel is unlocked using fingerprint, there's a multi
> layer animation that goes from my finger to whole screen, it looks like from bottom to top
> because fingger print is in bottom, we need that animation then we'll upgrade it, could you lanch
> a subagent that'll extract it from anidroid core?? and then give it to us in an image on how it
> looks in multiple frames(four max) and we'll edit it to our taste.

> extrating from android you may use rea repo plus reverse engineering skills

> then we should upgrade our logics and UI to clearly reflect all these error cases, and have self
> heal, auto retry, and short tastefull intrustions when needed in UI

**Interpretation.** Three distinct asks live here: (a) the cutout must actually work (the pack,
the gate, the honest refusal — the mechanics were fixed; the cutout itself is now the bigger
agent's assignment); (b) the **breeze** — a finger-origin, multi-layer ripple over the whole photo
while the matte computes, referencing the real Pixel unlock animation (extracted: 3 AGSL layers,
800 ms, no exit — `docs/design/cutout-breeze-reference.svg`), *awaiting the owner's taste pass over
the four frames before implementation — his explicit workflow: extract, show, "we'll edit it to
our taste", upgrade*; (c) the **self-heal school of UI**: error cases surfaced with live numbers,
auto-retry, short tasteful instructions — landed as the pack lifecycle (space/network re-arm,
honest Models rows, "Cutouts need a one-time download." + Set up).

## 3. Gate honesty — refusals must name their real cause

> why is it now saying phone is wram let it cool down then try cutout, like my phone temp is not
> really ot

**Interpretation.** The owner rejected a *forecast-based* "warm" refusal on a cool phone. Fixed:
refuse only on measured SEVERE heat or battery under the floor; the copy names the real cause. This
is now a standing product rule (the Gallery taste skill's honesty section).

## 4. Device sanctity — the heads-up incident (a new standing rule)

> Something got wrong few days ago… some setting one of the subagent or main agent changed that
> caused the notificaations like calls, nobroker hood approve disappove notification and some more
> insted of showing up as a popup from top started getting burried inside the notification tray

> then we should make rules in our docs and agents and memries to not do these kind of things
> that causes regressions, specailly if the regression is casued all over the android, make sure
> that these kind of things never happen again. also fix the current code and the already damaged
> android setting.

**Interpretation.** `heads_up_notifications_enabled=0` (adb-only reachable) had buried every
heads-up phone-wide. Restored to 1; the rule now lives in AGENTS.md, HANDOFF.md, the workflow and
the quality standard: **agents read device-global state, never write it; required changes are
proposed to the owner first.** The incident is recorded in `open-work.md`'s incident log.

## 5. Branch flexibility — main is the default, not a prohibition

> make sure that this is flexible enough so that when i do ask for seprate branch you can do it

**Interpretation.** After directing consolidation onto `main`, the owner explicitly kept branching
available. Recorded in AGENTS.md and open-work.md: main is the default integration point; his
latest explicit instruction always wins; when he asks for a branch, agents create and work on one
as the repo always has.

## 6. Message truth — every number follows live evidence

> I've deleted all the people data from explore page, but in the search coverage popup it's still
> showing 3612 of xyz photos checked, but i just deleted all data, there are more of such minnor
> bugs, scrape the code and find all the messaging is linked properly to real data. fix this as
> well, use taste skill.

**Interpretation.** The coverage popup's Faces count read the ML ledger (scheduling history that
never decrements) instead of the live faces table. Fixed and swept: 30 rows audited
(`docs/development/message-truth-sweep.md`), each message → code → data source → verdict. Standing
rule: a count that claims state reads live catalog evidence.

## 7. People parity with Google — the acceptance bar

> also our gallary is still making multiple groups for same person, which again we do not want,
> that's buggy behaviour, check our current state(new after i deleted the data), and check the
> google's gallary app's state, it only has one group with most of that person's images.

**Interpretation.** The product bar for People: **one group per person with most of that person's
photos, like Google's Gallery.** The clean regroup fixed the structural leak classes but did not
prove identity convergence (the largest person sat across four groups; the confirmed anchor did
not absorb the main body). This became the convergence brief relayed to the bigger agent, which
produced `docs/architecture/people-convergence.md` — the owner's labelling session (confirm ~10–20
faces in the biggest group, name/This-is-me) remains his pending prerequisite.

## 8. Deletion must lead to reprocessing

> i deleted the old face data and now new one is not getting processed

**Interpretation.** The purge emptied the catalog but left the scheduler's ledger claiming the
work done — nothing he could tap would restart it. Fixed and device-proven: the purge now
reconciles the ledger (`face evidence forgotten requeued=5121`), and the same reconcile heals an
already-broken phone.

## 9. People-first scheduling — percentage-divided, not full priority

> also btw, not even a single person is indexed yet, i thought indexing people is using cpu? if
> it's GPU great, i think it'll be super fast with gpu, why don't we give people priority over the
> embeddings, but not full priority like percentage divided, more time will be given to people

**Interpretation.** The owner's allocation decision: **faces take the larger share of indexing
time while their queue is deep, embeddings never go to zero.** He also asked the CPU/GPU question
about faces — measured answer: CPU today (YuNet 1-thread little cores, ArcFace 4-thread big cores,
ONNX Runtime, no GPU delegate); GPU qualification is a separate gated lane, never a flip on hope.
This scheduling design is now the bigger agent's assignment (GPU-usage sync across all features);
the stood-down lane preserved a faces-majority 70/30 restructure in the `timeshare` worktree,
uncommitted, with the measured facts (the live budget is 305–392 MB, not 614; a 1 MB detector
climb parks on bookkeeping).

## 10. Coordination model — the bigger agent and the relay channel

> bigger agent is handleing the people part and cutout part, also how to properly sync gpu usage
> between all the features that use GPU. let it handle it, you can read the doc it created for the
> people, and ask the subagents to wait till the main agents does it's work.

> is there anything tough that you want the bigger agent to look at? you can tell me i'll ask it

**Interpretation.** The owner established a two-tier model: a bigger coordinating agent owns
People, cutouts, and cross-feature GPU sharing; smaller lanes stand down and wait; the owner
himself is the relay between tiers. The convergence brief was relayed exactly this way and became
`people-convergence.md`.

## 11. The housework direction (this message)

> why is your subagent still going on? also while we stand down, do the housework, pull together
> docs, dedup, update stale info, cleanup stale stuff, make docs more usefull, less verbose, more
> tastefull, better connected, and gather together everything i've said in the conversation, now,
> before compactions, multiple level, and gather my idea, suggestions and direction together in
> docs, we did this dreaming excersise once, you can do it again to update. also check what are
> pending bugs i told you we need to work on but then we got ditracted by more important things.

**Interpretation.** While lanes wait: consolidate the meta-documentation (dedup, staleness,
verbosity, connections), and persist the owner's intent **before context compaction** — the
explicit purpose of this digest. Plus the pending-bug inventory (recorded alongside this digest).

---

## Pending bugs the owner raised (or were found on his behalf) and remain open

1. **The cutout breeze + outline animation** — his §2 vision; reference extracted; awaits his taste
   pass; now the bigger agent's assignment (with the whole cutout surface).
2. **The ormbg cutout pack + a real working cutout on device** — the pack lifecycle merged, but
   the download and a successful long-press cutout were **never proven on the phone**.
3. **W1** — the indexing watchdog is blind (`pending=-1`); it cannot rescue a lost successor.
4. **W5 remainder** — the Viewer's "N of M photos scanned for people" still reads the ledger; needs
   the durable per-photo checked marker (a contract change spanning People surfaces).
5. **W6** — `processing` is modelled but never published (honest null; needs the writer).
6. **W7** — a disconnected runtime still shows "waiting for a charger"; needs the shared
   connectivity contract across Sources/People/Settings/notification/onboarding.
7. **W8** — `docs/design/memories/scope.md` still carries committed conflict markers.
8. **Videos and zero-dimension images burn face-detection attempts** — 754 failed rows (521 are
   videos the decoder throws on, ~245 unreadable), each costing 3 attempts; ~1,300 more queued
   behind them. Needs a named skip reason (honest deferral, not failure).
9. **W2** — the phone drops off USB repeatedly (6+ times; again tonight at ~00:22 and ~02:0x);
   suspect the cable.
10. **The clone test package** on the phone from the earlier People lane — removal pending the
    owner's go-ahead (synthetic data only).
11. **Face threshold calibration** — uncalibrated post-preprocessing; blocked on the owner's
    labelling session (see §7).
12. **Search retrieval-agreement gate** — the labelled-relevance evaluation for semantic search
    quality; standing research gate (`acceleration-audit` lane).
13. **Owner UI walks never performed** — vault move in/out + refresh, viewer action parity (More →
    Trash / Move to Locked / Move out), the cutout gate's 8-step sequence.
