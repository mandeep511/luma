"""Read-only local People vector audit. Inputs may contain private biometric metadata.
Keep inputs/output outside Git (e.g. validation/). No network, image reads or identity labels.
Requires numpy. Group inconsistencies are candidates, not ground-truth recognition errors.
"""
import argparse, collections, json, os, pathlib, sqlite3
os.environ.setdefault('OPENBLAS_NUM_THREADS', '1')
import numpy as np

def stats(values):
    a = np.asarray(values, dtype=np.float64)
    if not a.size:
        return {'n': 0}
    return dict(n=int(a.size), **{k: round(float(v), 5) for k, v in
        zip(('min','p05','median','p95','max'), np.quantile(a, [0,.05,.5,.95,1]))})

def audit(catalog, limit=5000):
    db = sqlite3.connect(f'file:{pathlib.Path(catalog).resolve().as_posix()}?mode=ro', uri=True)
    db.row_factory = sqlite3.Row
    if db.execute('pragma quick_check').fetchone()[0] != 'ok':
        raise ValueError('Snapshot integrity check failed; take another WAL-aware snapshot')
    rows = [dict(r) for r in db.execute('''select f.*, m.revision current_revision,
        m.accessible source_accessible, m.hidden source_hidden from faces f
        left join media m on m.id=f.media_id order by f.id''')]
    constraints = [dict(r) for r in db.execute('select face_id,person_id,kind from face_constraints')]
    private_names = {r['id']: (r['name'] or '').strip().lower() for r in db.execute('select id,name from persons')}
    persons = {pid: bool(name) for pid,name in private_names.items()}
    result = {'faces': len(rows), 'assignment_counts': dict(collections.Counter(r['assignment'] for r in rows)),
        'producer_counts': dict(collections.Counter(str(r['embedding_producer']) for r in rows)),
        'dimension_counts': dict(collections.Counter(len(r['embedding']) if r['embedding'] else 0 for r in rows)),
        'constraints': dict(collections.Counter(r['kind'] for r in constraints)),
        'named_people': sum(persons.values())}
    visible = [r for r in rows if r['source_accessible'] == 1 and r['source_hidden'] == 0]
    current = [r for r in visible if r['embedding'] and r['embedding_producer'] is not None
               and r['embedding_revision'] == r['current_revision'] and r['assignment'] in (0,1,2,3)]
    result['visible_faces'] = len(visible)
    result['current_compatible_candidates'] = len(current)
    result['unknown_producer_visible_vectors'] = sum(bool(r['embedding']) and r['embedding_producer'] is None for r in visible)
    result['stale_revision_visible_vectors'] = sum(bool(r['embedding']) and r['embedding_revision'] != r['current_revision'] for r in visible)
    result['excluded_or_ineligible_visible_vectors'] = sum(bool(r['embedding']) for r in visible) - len(current)
    if len(current) > limit:
        current = [current[int(i)] for i in np.linspace(0,len(current)-1,limit)]
    result['sampled_faces'] = len(current)
    result['sample_limit'] = limit
    result['partitions'] = []
    for producer in sorted(set(r['embedding_producer'] for r in current)):
        part = [r for r in current if r['embedding_producer'] == producer]
        for dim in sorted(set(len(r['embedding']) for r in part)):
            group = [r for r in part if len(r['embedding']) == dim]
            x = np.array([np.frombuffer(r['embedding'],dtype=np.int8) for r in group],dtype=np.float32)
            norms = np.linalg.norm(x,axis=1)
            valid = norms > 1e-10
            zero = int((~valid).sum())
            group = [r for i,r in enumerate(group) if valid[i]]
            x = x[valid] / norms[valid,None]
            if not len(group):
                continue
            scores = x @ x.T
            ids = np.array([r['person_id'] or 0 for r in group])
            media = np.array([r['media_id'] for r in group])
            inside = (ids[:,None] == ids[None,:]) & (ids[:,None] != 0)
            triangle = np.triu(np.ones(scores.shape,dtype=bool),1)
            across = (ids[:,None] != ids[None,:]) & (ids[:,None] != 0) & (ids[None,:] != 0)
            np.fill_diagonal(inside,False)
            best_own = np.where(inside,scores,-2).max(axis=1)
            best_other = np.where(across,scores,-2).max(axis=1)
            suspicious = (best_own > -1.5) & (best_other > best_own + .04)
            details = []
            exemplars = {}
            centers = {}
            sampled_centers = {}
            for pid in sorted(set(ids)-{0}):
                ix = np.flatnonzero(ids == pid)
                matrix = scores[np.ix_(ix,ix)]
                values = matrix[np.triu_indices(len(ix),1)]
                center = x[ix].sum(axis=0); center /= max(np.linalg.norm(center),1e-10)
                centers[int(pid)] = center
                ordered = sorted(ix, key=lambda i: (-(group[i]['quality'] or 0),group[i]['id']))
                reps=[]; seen=set()
                for i in ordered:
                    if group[i]['media_id'] in seen: continue
                    reps.append(i); seen.add(group[i]['media_id'])
                    if len(reps) == 8: break
                exemplars[int(pid)] = reps
                sampled_center = x[reps].sum(axis=0)
                sampled_centers[int(pid)] = sampled_center / max(np.linalg.norm(sampled_center),1e-10)
                details.append({'person_id':int(pid),'named':persons.get(int(pid),False),
                    'faces':len(ix),'within':stats(values),'to_centroid':stats(x[ix] @ center),
                    'stronger_external_neighbor_faces':int(suspicious[ix].sum())})
            cross=[]
            pids=sorted(centers)
            for aidx,a in enumerate(pids):
                for b in pids[aidx+1:]:
                    nearest=float(scores[np.ix_(exemplars[a],exemplars[b])].max())
                    if nearest < .60: continue
                    centroid=float(sampled_centers[a] @ sampled_centers[b])
                    all_centroid=float(centers[a] @ centers[b])
                    ab=scores[np.ix_(exemplars[a],exemplars[b])]
                    strong=list(zip(*np.where(ab >= .66)))
                    independent=any(i!=ii and j!=jj for i,j in strong for ii,jj in strong)
                    named_v_unnamed=persons.get(a,False) != persons.get(b,False)
                    names_compatible=not private_names.get(a) or not private_names.get(b) or private_names[a]==private_names[b]
                    shared_media=set(media[ids==a]) & set(media[ids==b])
                    cross.append({'a':a,'b':b,'nearest_top8':round(nearest,5),
                        'centroid_top8':round(centroid,5),'centroid_all':round(all_centroid,5),
                        'names_compatible':names_compatible,'two_independent_matches':independent,
                        'named_unnamed_requires_corroboration':named_v_unnamed,'shared_photos':len(shared_media),
                        'below_current_merge_centroid_gate':centroid < .58})
            result['partitions'].append({'producer':producer,'dimension':dim,'faces':len(group),
                'zero_vectors':zero,'raw_norm':stats(norms),
                'within_groups':stats(scores[inside & triangle]),
                'same_photo_same_group_pairs':int((inside & triangle & (media[:,None]==media[None,:])).sum()),
                'faces_with_stronger_external_neighbor':int(suspicious.sum()),
                'groups':sorted(details,key=lambda z:-z['faces']),
                'strong_cross_group_pairs':sorted(cross,key=lambda z:-z['nearest_top8'])})
    db.close()
    return result

if __name__ == '__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('catalog'); p.add_argument('--output'); p.add_argument('--limit',type=int,default=5000)
    args=p.parse_args()
    if not 1 <= args.limit <= 5000: p.error('--limit must be 1..5000')
    result=audit(args.catalog,args.limit)
    output=json.dumps(result,indent=2)
    if args.output: pathlib.Path(args.output).write_text(output,encoding='utf-8')
    else: print(output)
