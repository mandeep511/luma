"""Export a private Gallery catalog snapshot for offline People experiments.
No network, inference or database mutations. Keep the NPZ/metadata in ignored private storage.
Requires numpy. Input must be a WAL-consistent catalog backup, not a DB copied without its WAL.
"""
import argparse
from contextlib import closing
import hashlib
import json
from pathlib import Path
import sqlite3
import numpy as np


def export_vectors(catalog, output):
    source = Path(catalog).resolve()
    with closing(sqlite3.connect(source.as_uri() + '?mode=ro', uri=True)) as db:
        db.row_factory = sqlite3.Row
        if db.execute('pragma quick_check').fetchone()[0] != 'ok':
            raise ValueError('Catalog integrity check failed; obtain a new WAL-aware backup')
        rows = [dict(row) for row in db.execute('''select f.*, m.revision current_revision,
            m.accessible, m.hidden from faces f left join media m on m.id=f.media_id order by f.id''')]
        persons = [dict(row) for row in db.execute('select * from persons')]
        constraints = [dict(row) for row in db.execute('select * from face_constraints')]
        schema = db.execute('pragma user_version').fetchone()[0]
    vectors = [r for r in rows if r['embedding'] is not None and len(r['embedding']) == 512]
    raw = np.stack([np.frombuffer(r['embedding'], dtype=np.int8) for r in vectors]) if vectors else np.empty((0,512), np.int8)
    values = raw.astype(np.float32)
    norms = np.linalg.norm(values, axis=1)
    values /= np.maximum(norms[:, None], 1e-9)
    fields = {'face':'id', 'media':'media_id', 'person':'person_id', 'cluster':'cluster_id',
              'revision':'embedding_revision', 'current_revision':'current_revision',
              'assignment':'assignment', 'size':'size_px', 'ambiguous':'ambiguous'}
    arrays = {key: np.array([r[field] if r[field] is not None else -1 for r in vectors], np.int64)
              for key,field in fields.items()}
    visible = np.array([r['accessible'] == 1 and r['hidden'] == 0 for r in vectors], bool)
    producer = np.array([r['embedding_producer'] or '' for r in vectors], dtype=str)
    eligible = visible & (norms > 0) & (producer != '') & (arrays['revision'] == arrays['current_revision'])
    eligible &= np.isin(arrays['assignment'], [0,1,2,3]) & (arrays['size'] >= 40)
    arrays.update(raw=raw, x=values, eligible=eligible, source_visible=visible, producer=producer,
                  quality=np.array([r['quality'] if r['quality'] is not None else np.nan for r in vectors], np.float32))
    output = Path(output)
    output.parent.mkdir(parents=True, exist_ok=True)
    np.savez_compressed(output, **arrays)
    metadata = {'schema':schema, 'face_rows':len(rows), 'vector_rows':len(vectors),
                'eligible_vectors':int(eligible.sum()), 'zero_vectors':int((norms == 0).sum()),
                'catalog_sha256':hashlib.sha256(source.read_bytes()).hexdigest(),
                'persons':persons, 'constraints':constraints,
                'note':'Private labels and biometric vectors. Automatic ambiguity is reconsiderable, not an exclusion.'}
    output.with_suffix('.metadata.json').write_text(json.dumps(metadata,indent=2)+'\n', encoding='utf-8')
    return metadata


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('catalog')
    parser.add_argument('--output', required=True, help='Private .npz destination, e.g. validation/people/faces.npz')
    args = parser.parse_args()
    result = export_vectors(args.catalog, args.output)
    print(f"Exported {result['vector_rows']} vectors; {result['eligible_vectors']} eligible; input unchanged. Keep output private.")
