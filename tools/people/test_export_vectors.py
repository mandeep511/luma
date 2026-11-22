import hashlib
from pathlib import Path
import sqlite3
import tempfile
import unittest
import numpy as np
from export_vectors import export_vectors


class ExportVectorsTest(unittest.TestCase):
    def test_signed_vectors_provenance_and_review_are_exported_without_mutation(self):
        with tempfile.TemporaryDirectory() as directory:
            dbfile=Path(directory)/'private # catalog.db'
            db=sqlite3.connect(dbfile)
            db.executescript('''create table media(id integer,revision integer,accessible integer,hidden integer);
                create table faces(id integer,media_id integer,person_id integer,cluster_id integer,
                embedding_revision integer,assignment integer,size_px integer,ambiguous integer,
                quality real,embedding_producer text,embedding blob);
                create table persons(id integer,name text);
                create table face_constraints(face_id integer,person_id integer,kind integer);
                insert into media values(1,7,1,0); insert into persons values(8,'synthetic');''')
            vector=bytes([128,127]+[0]*510)
            for face,revision,assignment in [(1,7,1),(2,6,1),(3,7,4)]:
                db.execute('insert into faces values(?,?,?,?,?,?,?,?,?,?,?)',
                    (face,1,8,9,revision,assignment,80,1,.9,'test',vector))
            db.commit();db.close()
            before=hashlib.sha256(dbfile.read_bytes()).hexdigest()
            destination=Path(directory)/'faces.npz'
            result=export_vectors(dbfile,destination)
            with np.load(destination) as data:
                self.assertEqual(data['raw'][0,0],-128)
                self.assertEqual(data['eligible'].tolist(),[True,False,False])
                np.testing.assert_allclose(np.linalg.norm(data['x'],axis=1),1,atol=1e-6)
                self.assertEqual(data['ambiguous'][0],1)
            self.assertEqual(result['eligible_vectors'],1)
            self.assertEqual(before,hashlib.sha256(dbfile.read_bytes()).hexdigest())


if __name__=='__main__':unittest.main()
