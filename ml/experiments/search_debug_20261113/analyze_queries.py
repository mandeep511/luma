"""Local-only search reproduction; inputs and output contain private library metadata.

python analyze_queries.py --catalog <pulled luma-catalog.db> --queries <search-query-vectors.json> --out <ignored diagnostics.json>
Keep the SQLite WAL beside the DB. Never commit the inputs/output.
"""
import argparse
import json
import sqlite3
from pathlib import Path

import numpy as np


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--catalog", type=Path, required=True)
    parser.add_argument("--queries", type=Path, required=True)
    parser.add_argument("--out", type=Path, required=True)
    args = parser.parse_args()
    db = sqlite3.connect(args.catalog)
    model, scales = db.execute("SELECT model, scales FROM vector_spaces WHERE active=1 AND space='image'").fetchone()
    scales = np.frombuffer(scales, dtype="<f4")
    rows = db.execute("SELECT v.media_id,v.bits,v.quant,m.uri,m.display_name FROM media_vectors v JOIN media m ON m.id=v.media_id JOIN kv_state k ON k.key='ml.image.identity:' || m.id AND k.value=v.model || ':' || m.revision WHERE v.space='image' AND v.model=? AND m.accessible=1 AND m.hidden=0 AND m.kind=0 ORDER BY v.seq", (model,)).fetchall()
    quant = np.stack([np.frombuffer(row[2], dtype=np.int8) for row in rows])
    decoded = quant * scales
    norms = np.linalg.norm(decoded, axis=1)
    sign = np.stack([np.unpackbits(np.frombuffer(row[1], dtype=np.uint8), bitorder="little") for row in rows])
    result = {"model": model, "indexed": len(rows), "queries": []}
    for query in json.loads(args.queries.read_text()):
        if "vector" not in query:
            result["queries"].append(query)
            continue
        vector = np.array(query["vector"], dtype=np.float32)
        vector /= np.linalg.norm(vector)
        distance = np.sum(sign != (vector > 0), axis=1)
        candidates = np.argsort(distance, kind="stable")[:500]
        dot = decoded @ vector
        cosine = dot / np.maximum(norms, 1e-12)
        ranked = candidates[np.argsort(-dot[candidates], kind="stable")]
        exact = np.argsort(-cosine, kind="stable")
        result["queries"].append({"query": query["query"], "query_model": query["model"], "above_008": int(np.sum(dot[candidates] >= .08)), "score_percentiles": np.percentile(dot, [0,25,50,75,90,99,100]).tolist(), "top20_prefilter_dot_recall": len(set(ranked[:20]) & set(np.argsort(-dot)[:20])) / 20, "top20_exact_cosine_recall": len(set(ranked[:20]) & set(exact[:20])) / 20, "top": [{"rank": j+1, "id": rows[i][0], "score": float(dot[i]), "cosine": float(cosine[i]), "hamming": int(distance[i]), "uri": rows[i][3], "name": rows[i][4]} for j,i in enumerate(ranked[:200])]})
    args.out.write_text(json.dumps(result, indent=2))
    for query in result["queries"]:
        print(query["query"], {key: value for key, value in query.items() if key not in ("query", "top")})
        for row in query.get("top", [])[:8]:
            print(" ", row["rank"], row["id"], round(row["score"], 4), row["name"])


if __name__ == "__main__":
    main()
