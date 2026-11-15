# Embedding vector forensics — 15 November 2026

**Recommendation: (ii), with a qualification limit.** The saved vectors show small, broad numeric
drift, largely preserved neighbourhoods, and real rank changes. Keep CPU/GPU and index-role
configurations space-tagged; rebuild the index when switching configuration. These ten images do
not establish that the rank changes are negligible for product relevance. There is no evidence here
of a global axis permutation requiring a rotation repair, and no permission to mix spaces or flip
the default. Larger-corpus/labelled relevance and production 70-token quality are **UNMEASURED**.

## Instrument and provenance

All numbers below are **MEASURED host recomputations** using NumPy float64 cosine and stable ranking
on the saved API-output vectors: 10 image IDs, 24 queries, full 768 and stored normalized 256 dimensions.
[Script](../../../../ml/acceleration/forensics.py), [aggregate output](../../../../ml/acceleration/reports/vector-forensics-2026-11-15.json)
include input SHA-256, per-asset deltas, every dimension's RMS/mean signed delta, strongest axes,
nearest neighbours, cluster partitions, and both retrieval shapes. Raw vectors/query text are not
copied into the output. Device inference, timing, memory, battery and thermals were not measured by
this analysis. Original capture battery/thermal and all config fields are **UNMEASURED** in these dumps.

Input directory: `acceleration-audit/ml/acceleration/reports/viability/` in the workspace containing
main. `space-dump-cpu.json` is the reference; `space-dump-gpu.json`/`-2.json` are the combined GPU
FP32 captures per the companion migration report; `space-dump-gpu-default-0.json` is default dtype;
`dump-role-a.json`/`dump-role-b.json` are index/query roles. Companion default/role logs say `tokens=0`
(engine default), **not production 70**. Dumps omit build/prep/cache identities, so these comparisons
must not be presented as a controlled token sweep. Exact cosines below belong to these hashed dumps,
not to the ledger's earlier bake-off vectors. No acceptance threshold was changed: this is diagnosis,
not backend qualification.

## Coordinate drift

CPU→GPU image cosine (all ten per-asset rows remain in the aggregate output):

| Scope | FP32 mean / min | Default dtype mean / min |
|---|---:|---:|
| Full 768 | .997380 / .994517 | .996456 / .992809 |
| Stored 256 | .997779 / .995638 | .997005 / .993742 |

The lowest full FP32 asset is 1169; default assets 1169 and 3480 are .992809 and .992833.

All 768 dimensions move. For default dtype, the strongest dimension contributes only **0.589%**
of squared delta, the strongest ten **4.176%**, and **228 dimensions** account for half. Leading
zero-based axes: **129, 185, 241, 218, 204**. RMS delta **.003038**, signed mean **.00000425**.
FP32's strongest ten account for **4.719%**; **222 dimensions** account for half. This is broad,
nonuniform drift, not a few saturated coordinates or a constant offset; the tensors needed to
attribute it to quantization versus arithmetic are **UNMEASURED**.

Default full vectors flip **262/7,680** coordinate signs, with no axis reversed for every image.
The CPU absolute component at a flip is at most **.012332**. Best signed-axis matching retains
**765/768** identity axes; it cannot explain the residual as an exact signed permutation. Ten
observations cannot identify or rule out a general 768-dimensional rotation: fitting one would be
underdetermined.

At the dump boundary, CPU norms are **.999999424–1.000000244**, GPU default norms
**.999999460–1.000000015**; stored norms are within **4.2e-8** of one. Analysis re-normalization
returns unit norms to float64 precision. **Raw pre-normalization norms are UNMEASURED**: normalized
API outputs cannot reveal an earlier scaling/normalization stage. There is no observed systematic
shorter-GPU norm at this boundary.

## Neighbours and retrieval

Image→image nearest-neighbour agreement is **9/10** full for both FP32 and default; stored default
is **8/10**. Mean top-three neighbour overlap is **.9667** full for both; stored default **.9000**.
Single-linkage partitions at two and three clusters are identical within each dimension scope;
nearest-neighbour order is not identical. Full default pairwise cosine changes by at most **.010269**.

CPU/CPU reference versus candidate retrieval, means over 24 queries:

| Scope / candidate | Top-1 | Top-3 | Top-5 | Spearman |
|---|---:|---:|---:|---:|
| Full GPU/GPU FP32 | .9583 | .9167 | .9833 | .9682 |
| Full GPU/GPU default | .9167 | .9167 | .9583 | .9621 |
| Full GPU role split | .8750 | .9028 | .9500 | .9591 |
| Full CPU text / GPU default images | .9167 | .9444 | .9500 | .9616 |
| Stored GPU/GPU default | .9583 | .9306 | .9500 | .9712 |
| Stored CPU text / GPU default images | .9583 | .9444 | .9500 | .9737 |

**Top-10 recall/overlap loss is 0.000, but this is a tautology:** ten candidates always fill the same
top ten, even when completely reversed. Top-50 and CPU-top10-in-GPU-top50 are equally vacuous here.
Thus the historical claim “identical top-10” means set membership, **not identical order or qualified
relevance**. Cross-space scores are diagnostics only. A top-one disagreement is not by itself a
labelled relevance loss; product quality remains **UNMEASURED**.

## Repeatability and decision boundary

The two saved FP32 GPU files are bit-identical for 10 images and 24 queries, including identical
whole-file SHA-256 (`1a14d116…607d`). Saved-output equality is **MEASURED**; independent repeated
inference cannot be proven from identical files alone. CPU repeat is **UNMEASURED**:
`cpu-images-raw.json` contains ten `not prepared` errors. Default GPU same-role repeat and index-role
repeat are **UNMEASURED**. Default combined versus query-role text is bit-identical; this is a
cross-role comparison, not a same-config repeat. Combined versus index-role image cosine is
**.999808 mean / .999634 min** full, so the index role must remain pinned and tagged.

Next qualification must use independently logged CPU and GPU reruns, pinned config/build/input
hashes, and a corpus larger than 50 with labelled positives and distractors. Preserve the registered
ranking gates, add informative small-k diagnostics, and never pass a gate whose k covers the corpus.

Reproduce from main (no device or Gradle):

```powershell
python ml/acceleration/forensics.py --dumps ../acceleration-audit/ml/acceleration/reports/viability --out ml/acceleration/reports/vector-forensics-2026-11-15.json
python -m unittest discover -s ml/acceleration -p test_forensics.py -v
```

**Verification:** 7 math-regression tests passed: reversed-rank/top10 degeneracy, permutation
sensitivity, normalization boundary, zero/mismatched inputs, signed-axis permutation detection,
self-neighbour exclusion/clustering, and failed-repeat handling. These verify the analysis math,
not native inference or accelerator qualification.

## Later production-prefix probe: comparison control warning

The new `gpu-query-none128-a` native probe uses the production-style input
`task: search result | query: <query>` (`EmbeddingProbeService.kt`, debug source), whereas the old
SPACE_DUMP probe source embeds `<query>` directly with **no task prefix** (saved
`viability-app/.../service/MlHost.kt:1033`, also `patch_roles.py:147`). Matching the 24 JSON query
labels does not make these encoder inputs identical. The new-to-old full query cosine
**.869282 mean / .833736 min** is **MEASURED but uncontrolled**; it cannot establish a vision-NONE
basis change, role equivalence, token-budget effect or quality loss. The same warning applies to
new queries ranked against the old image dump. Production-prefix role equivalence remains
**UNMEASURED** pending a paired new-build, same-prefix/same-budget GPU/GPU versus GPU/NONE run.
The old-to-old forensic tables above remain valid comparisons of their saved plain-query inputs.
