"""Offline diagnostics for the frozen embedding dumps. Never qualifies a backend.

Run: python ml/acceleration/forensics.py --dumps PATH --out PATH
Requires NumPy (already used by the ML experiments). Raw vectors stay in the input files.
"""
from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path

import numpy as np


def load(path: Path, kind: str, field: str):
    data = json.loads(path.read_text(encoding="utf-8-sig"))
    rows = data[kind] if isinstance(data, dict) else data
    key = "image_id" if kind == "images" else "query"
    out = {}
    for row in rows:
        if row.get("error"):
            continue
        if key not in row or field not in row:
            raise ValueError(f"Missing {key}/{field} in {path.name}")
        vector = np.asarray(row[field], dtype=np.float64)
        if vector.ndim != 1 or not len(vector) or not np.isfinite(vector).all():
            raise ValueError(f"Invalid vector in {path.name}")
        if row[key] in out:
            raise ValueError(f"Duplicate id in {path.name}")
        out[row[key]] = vector
    return out


def unit(x):
    norms = np.linalg.norm(x, axis=-1, keepdims=True)
    if (norms == 0).any():
        raise ValueError("Zero vector")
    return x / norms


def ranks(scores, ids):
    # Stable input ids resolve ties identically in both spaces.
    return [ids[i] for i in np.argsort(-scores, kind="stable")]


def agreement(a, b, ks=(1, 3, 5, 10)):
    if not a or len(a) != len(b) or set(a) != set(b):
        raise ValueError("Rankings must cover the same nonempty corpus")
    n = len(a)
    pos = {v: i for i, v in enumerate(b)}
    rho = 1 - 6 * sum((i - pos[v]) ** 2 for i, v in enumerate(a)) / (n * (n*n - 1)) if n > 1 else 1.0
    return {**{f"overlap_at_{k}": len(set(a[:k]) & set(b[:k])) / min(k,n) for k in ks}, "spearman": rho}


def summary(rows):
    if not rows:
        raise ValueError("No observations")
    return {k: {"mean": float(np.mean([r[k] for r in rows])), "min": float(min(r[k] for r in rows))} for k in rows[0]}


def compare_vectors(a, b):
    ids = sorted(a)
    if ids != sorted(b):
        raise ValueError("Vector sets differ")
    x0, y0 = np.stack([a[i] for i in ids]), np.stack([b[i] for i in ids])
    if x0.shape != y0.shape:
        raise ValueError("Dimensions differ")
    x, y = unit(x0), unit(y0)
    delta = y - x
    energy = np.sum(delta*delta, axis=0)
    total = float(energy.sum())
    order = np.argsort(-energy, kind="stable")
    cos = np.sum(x*y,axis=1)
    sign = (x*y < 0)
    def normrange(v):
        n = np.linalg.norm(v, axis=1)
        return [float(n.min()),float(n.max())]
    # A signed permutation is an exact hypothesis, not a rotation fit with n << dimensions.
    # For each GPU coordinate, find the most similar CPU coordinate across the 10 images.
    xn = unit(x.T)
    yn = unit(y.T)
    columns = xn @ yn.T
    best = np.argmax(np.abs(columns),axis=0)
    identity_abs = np.abs(np.diag(columns))
    best_abs = np.max(np.abs(columns),axis=0)
    return {
        "n": len(ids), "dims": x.shape[1],
        "per_asset": [{"id": i,"cosine": float(cos[j]),"l2_delta":float(np.linalg.norm(delta[j])),"max_abs_delta":float(np.abs(delta[j]).max()),"sign_flips":int(sign[j].sum())} for j,i in enumerate(ids)],
        "cosine_mean":float(cos.mean()),"cosine_min":float(cos.min()),
        "norms_at_dump_boundary": {"reference":normrange(x0),"candidate":normrange(y0),"reference_after_analysis_normalization":normrange(x),"candidate_after_analysis_normalization":normrange(y)},
        "raw_pre_normalization_norms": "UNMEASURED: dumps contain API output, not pre-normalization tensors",
        "dimensions": {
            "all_moved":int(np.count_nonzero(energy)),
            "per_dimension_rms_delta":np.sqrt(np.mean(delta*delta,axis=0)).round(9).tolist(),
            "per_dimension_mean_signed_delta":delta.mean(axis=0).round(9).tolist(),
            "top_1_energy_share":float(energy[order[:1]].sum()/total) if total else 0.,
            "top_10_energy_share":float(energy[order[:10]].sum()/total) if total else 0.,
            "top_10_percent_energy_share":float(energy[order[:max(1,len(order)//10)]].sum()/total) if total else 0.,
            "dims_covering_half_energy":int(np.searchsorted(np.cumsum(energy[order]),total*.5)+1) if total else 0,
            "worst_16_zero_based": [{"dim":int(k),"energy_share":float(energy[k]/total) if total else 0.,"mean_signed_delta":float(delta[:,k].mean()),"max_abs_delta":float(np.abs(delta[:,k]).max())} for k in order[:16]],
            "global_signed_mean_delta":float(delta.mean()),"rms_delta":float(np.sqrt(np.mean(delta*delta))),
        },
        "signs": {"flipped_total":int(sign.sum()),"coordinates":int(sign.size),"max_abs_cpu_at_flip":float(np.abs(x[sign]).max()) if sign.any() else 0.,"axes_reversed_for_every_asset":np.where(sign.all(axis=0))[0].tolist()},
        "axis_diagnostic": {"identity_nearest_axis_count":int((best==np.arange(x.shape[1])).sum()),"axis_count":x.shape[1],"min_identity_column_cosine":float(np.diag(columns).min()),"best_signed_permutation_max_column_residual_l2":float(np.sqrt(np.maximum(0,2-2*best_abs)).max()),"mean_best_axis_gain_in_abs_column_cosine":float(np.mean(best_abs-identity_abs)),"limitation":"10 image observations cannot identify a general 768-D rotation; no fitted rotation is treated as evidence."},
    }


def clusters(scores, ids, target):
    groups = {i:{i} for i in ids}
    owner = {i:i for i in ids}
    edges = sorted(((-float(scores[a,b]), ids[a],ids[b]) for a in range(len(ids)) for b in range(a+1,len(ids))))
    for _,a,b in edges:
        p,q=owner[a],owner[b]
        if p==q: continue
        for v in groups[q]: owner[v]=p
        groups[p] |= groups.pop(q)
        if len(groups)==target: break
    return sorted(sorted(g) for g in groups.values())


def neighbours(a,b):
    ids=sorted(a)
    if ids!=sorted(b): raise ValueError("Corpora differ")
    x,y=unit(np.stack([a[i] for i in ids])),unit(np.stack([b[i] for i in ids]))
    sx,sy=x@x.T,y@y.T
    upper=np.triu_indices(len(ids),1)
    pair_delta=np.abs(sy[upper]-sx[upper])
    rows=[]
    for j,i in enumerate(ids):
        ca,cb=sx[j].copy(),sy[j].copy()
        ca[j]=cb[j]=-np.inf
        ra,rb=ranks(ca,ids)[:-1],ranks(cb,ids)[:-1]
        rows.append({"id":i,"cpu_top3":ra[:3],"gpu_top3":rb[:3],**agreement(ra,rb,(1,3,5))})
    return {"summary":summary([{k:v for k,v in r.items() if k not in ('id','cpu_top3','gpu_top3')} for r in rows]),"per_asset":rows,"pairwise_cosine_abs_delta_mean":float(pair_delta.mean()),"pairwise_cosine_abs_delta_max":float(pair_delta.max()),"single_linkage_clusters":{str(k):{"cpu":clusters(sx,ids,k),"gpu":clusters(sy,ids,k)} for k in (2,3)}}


def retrieval(ci,gi,cq,gq):
    ids=sorted(ci)
    if ids != sorted(gi) or sorted(cq)!=sorted(gq): raise ValueError("Inputs differ")
    cx,gx=unit(np.stack([ci[i] for i in ids])),unit(np.stack([gi[i] for i in ids]))
    same,mixed=[],[]
    for q in sorted(cq):
        ref=ranks(cx @ unit(cq[q]),ids)
        same.append(agreement(ref,ranks(gx @ unit(gq[q]),ids)))
        mixed.append(agreement(ref,ranks(gx @ unit(cq[q]),ids)))
    return {"queries":len(cq),"images":len(ids),"same_space_cpu_cpu_vs_gpu_gpu":summary(same),"cross_space_cpu_text_gpu_images":summary(mixed),"top10_caveat":"With 10 images overlap/recall@10 and @50 equal 1 for every permutation; these gates cannot qualify retrieval. @1/3/5 and Spearman are diagnostic, not labelled relevance."}


def repeat(a,b):
    common=sorted(set(a)&set(b))
    if not common: return {"status":"UNMEASURED","reason":"No successful matching vectors"}
    if set(a)!=set(b): raise ValueError("Incomplete repeat")
    x,y=np.stack([a[i] for i in common]),np.stack([b[i] for i in common])
    return {"status":"MEASURED","n":len(common),"exact_equal":bool(np.array_equal(x,y)),"cosine_min":float(np.min(np.sum(unit(x)*unit(y),axis=1))),"max_abs_delta":float(np.max(np.abs(x-y)))}


def analyze(folder):
    names=['space-dump-cpu.json','space-dump-gpu.json','space-dump-gpu-2.json','space-dump-gpu-default-0.json','dump-role-a.json','dump-role-b.json','cpu-images-raw.json']
    result={"measurement_status":"MEASURED: host recomputation of saved API vectors; no new device inference","provenance":{"instrument":"NumPy float64 cosine and stable descending ranking; stored/full evaluated separately","source_sha256":{n:hashlib.sha256((folder/n).read_bytes()).hexdigest() for n in names},"configuration":"CPU reference vs GPU FLOAT32 combined encoder (gpu/gpu-2 repeats); separate GPU default-dtype combined and role-split comparisons. Original dumps omit prep/token/cache/build metadata; companion logs identify dtype/role, not all controls. tokens=0 requests the engine default; this is not evidence for production 70 tokens. FP32 classification follows the companion migration report; the first GPU log itself omits dtype. No token-sweep inference is justified.","thermal_battery":"UNMEASURED for original captures; not encoded in these vector dumps. No performance/thermal claim is made."},"scopes":{}}
    for field in ('full_vector','vector'):
        def get(n,kind='images'): return load(folder/n,kind,field)
        cpu,fp32,fp16,role=get(names[0]),get(names[1]),get(names[3]),get(names[4])
        cq,q32,q16,qr=get(names[0],'queries'),get(names[1],'queries'),get(names[3],'queries'),get(names[5],'queries')
        result['scopes'][field]={
            "cpu_vs_gpu_fp32":compare_vectors(cpu,fp32),
            "cpu_vs_gpu_default":compare_vectors(cpu,fp16),
            "combined_vs_index_role_default":compare_vectors(fp16,role),
            "neighbours_fp32":neighbours(cpu,fp32),"neighbours_default":neighbours(cpu,fp16),
            "retrieval_fp32":retrieval(cpu,fp32,cq,q32),"retrieval_default":retrieval(cpu,fp16,cq,q16),"retrieval_role_split":retrieval(cpu,role,cq,qr),
            "repeatability":{"cpu_images":repeat(cpu,get(names[6])),"gpu_fp32_images":{**repeat(fp32,get(names[2])),"provenance":"MEASURED saved-output equality only. Entire dump files have the same SHA256; independent invocation provenance UNMEASURED from these files."},"gpu_fp32_queries":{**repeat(q32,get(names[2],'queries')),"provenance":"MEASURED saved-output equality only; see image comparison provenance."},"default_combined_vs_query_role":repeat(q16,qr),"gpu_default_repeat":"UNMEASURED: only one combined-engine default-dtype dump; role change is not a repeat","index_role_repeat":"UNMEASURED: one role-index dump"},
        }
    return result


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--dumps',type=Path,required=True)
    parser.add_argument('--out',type=Path,required=True)
    args=parser.parse_args()
    report=analyze(args.dumps)
    args.out.parent.mkdir(parents=True,exist_ok=True)
    args.out.write_text(json.dumps(report,indent=2,allow_nan=False)+'\n',encoding='utf-8')
    print(f"Wrote {args.out} (diagnostic only; backend qualification remains UNMEASURED)")

if __name__=='__main__': main()
