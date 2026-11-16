# Open work — branches, pending device runs, and what is not done

A living index. One row per branch, one section per pending device operation. When something lands,
delete its row and let the commit carry the detail — this file is a queue, not a history.

Last updated: 2026-11-16, after the afternoon integration.

---

## The branch to try

| Branch | Contains |
|---|---|
| **`wave/2026-11-16`** | Everything: Locked Folder + first-run setup + illustration, text copy, day pivot, cutout affordance (glow off) and delight pass, sheet scrolling, vector-based progress, one storage fact, density 3/4/5/7, trash retention, "Checking…" states, drain successor + watchdog, per-launch reseed fix, and vector certification. DB **v10**, wire **v10**. |

`main` (`01f16b0`) holds only the drain-completion fix and the docs. The wave is the branch to judge.

**Installing is one-way**: the phone migrated `8 → 10`.

**Always pass `-s 51031VDAQ0008S`.** An emulator (`emulator-5554`) is usually also attached and a bare
`adb install` will silently target whichever is first. That already happened once.

---

## Pending device runs — do these first

### 1. Restore the owner's photo

Still in the vault: `IMG-20261116-WA0001.jpg`, media `23574`, taken **16 Nov 2026 02:12:56 IST**,
`hidden = 4`, entry `READY`. The WhatsApp folder makes it a *foreign source* — the exact case that
used to duplicate.

```powershell
adb -s 51031VDAQ0008S install -r app\app\build\outputs\apk\debug\app-debug.apk
adb -s 51031VDAQ0008S shell am broadcast -n app.luma.gallery.debug/app.luma.app.DebugVaultReceiver -a app.luma.debug.VAULT_RESTORE
```

Prove it: `vault_entries` empty · exactly one row for that name · `hidden = 0` · All shows it under
**16 Nov 2026** · the log reads `restored=1 reused=1 discarded=0 failed=0` (reused, not restored, when
the source row still exists).

### 2. Certify the vectors the resets orphaned

`done` climbs while `vectors` stays at 2,825 — the drain is re-embedding photos that already have
vectors. ~2,700–2,745 rows are affected (inferred; only the device's own summary line counts).

```powershell
adb -s 51031VDAQ0008S shell am broadcast -a app.luma.debug.CERTIFY_VECTORS -p app.luma.gallery.debug
```

Prove it: one `certify done scanned=… certified=… skipped=… vectorsBefore=2825 vectorsAfter=2825`,
no `certify mismatch`, `queued − certified == queued_after`, `failed` unchanged at 286, catalog
`media_vectors` unchanged, and the UI's `searchable` leaves 82 for ~2,810–2,825. Then a second run
must certify **0**.

`certified` counts ledger rows, `searchable` counts photos — shared fingerprints make them differ on
purpose. Do not compare the two directly.

---

## Known defects not yet fixed

| # | Defect | Evidence | Impact |
|---|---|---|---|
| W1 | **The watchdog is blind** | `index watchdog decision=idle reason=app-visible pending=-1 scheduled=1` | It cannot read the pending count, so it will not rescue a lost successor. It fails safe, but it isn't the safety net it was built to be. |
| W2 | **The phone drops off USB mid-run** | Three separate passes lost the device during install or verification | Each drop costs a full build-install cycle. Suspect cable or USB power-saving before the next device pass. |
| W3 | Drain throughput is low while other nodes are backlogged | ~11–20 images/min versus 32–50 measured earlier | Polluted by duplicate work today; re-measure after certification. |
| W4 | `IndexWork.shouldShow` still tests only `kind != Off` | code | With no keeper alive it could post an idle/complete line. The keeper owns the ID while hidden, so it does not happen in practice. |
| W5 | People / Viewer "checked for faces" read the ledger | code | A catalog-based count would go down and never reach the total; needs a per-photo face-analysis marker. |
| W6 | `processing` is modelled but never published | code | The `N processing` copy exists and is tested; nothing supplies the number. Left `null` rather than faked. |
| W7 | Disconnected runtime still claims a wait reason | `open-work.md` §Needs a contract change | "Waiting for a charger" can show while the ML link is down. Needs `RuntimeConnected` on the shared status. |
| W8 | `docs/design/memories/scope.md` has committed conflict markers | pre-existing | Cosmetic, but it is a doc that no longer parses as one. |

---

## Needs a contract change

**Runtime connectivity on the shared indexing status.** `RuntimeSnapshot.connected: Boolean` plus
`IndexingStatus.runtimeConnected: Boolean?` (null = no answer); false/unknown outranks phase and wait;
counts stay committed-catalog facts. Producer `MlIndexingStatusSource`; readers: Sources headline,
People stage, Settings AI copy, notification, onboarding. Wants tests per reader. Not applied because
it spans four merged surfaces.

---

## Research branches (docs only)

| Branch | Contains |
|---|---|
| `explore/ui-ux` | `docs/research/competitive/gallery-patterns-2026-11-16.md` — decompiled Gallery 1.9.4 and Photos 8.0.0 strings, three patterns to steal, second-maximum refusals, three signature moments |
| `acceleration-audit` | Retrieval-agreement harness, embedding-space forensics, labelled-relevance harness, acceleration reports and patches |

On `main`: the research series at `docs/research/embedding-acceleration/`, the model surveys at
`docs/research/models/`, the cutout spec, and the two skills — `.agents/skills/taste` (v2.0) and
`.agents/skills/model-discovery`.

---

## Deliberate gaps in shipped features

1. **Locked Folder is not encrypted at rest.** App-sandboxed and excluded from backup, not scrambled.
   The spec's encrypted space is open, and the setup flow says so in plain words.
2. **Videos are not admitted** to Locked.
3. **Search inside Locked is filename-only** — no OCR, no vectors, by design.
4. **The cutout glow is off.** It enables only after the 200-photo calibration clears precision 0.90 /
   recall 0.50, and the audit file is what makes that study possible.

---

## Next actions, in order

1. Plug the phone in. Restore the photo. Certify the vectors. Both sequences above.
2. Fix W1 — the watchdog must read the durable pending count.
3. Re-measure throughput after certification, with the other node backlogs in mind.
4. Decide W7, the connectivity contract, and land it in one pass across its four readers.
5. Judge the wave: keep/cut per feature, then merge to `main` and delete this file's resolved rows.
