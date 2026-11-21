import pathlib,sqlite3,tempfile,unittest
from audit_vectors import audit

class AuditTests(unittest.TestCase):
    def test_quantization_provenance_and_private_names_stay_out_of_report(self):
        with tempfile.TemporaryDirectory() as d:
            path=pathlib.Path(d)/'catalog.db'
            with sqlite3.connect(path) as db:
                db.executescript('''create table media(id integer, revision integer,accessible integer,hidden integer);
                create table faces(id integer,media_id integer,person_id integer,assignment integer,
                    embedding blob,embedding_producer text,embedding_revision integer,quality real);
                create table persons(id integer,name text);
                create table face_constraints(face_id integer,person_id integer,kind integer);''')
                db.executemany('insert into media values (?,0,1,0)',[(1,),(2,),(3,),(4,)])
                db.executemany('insert into persons values (?,?)',[(1,'private-person-name'),(2,None)])
                for i,(pid,vec,producer,revision) in enumerate([
                    (1,bytes([100,0]),'p',0),(1,bytes([100,0]),'p',0),
                    (2,bytes([100,0]),'p',0),(2,bytes([0,100]),'other',1)],1):
                    db.execute('insert into faces values (?,?,?,?,?,?,?,?)',(i,i,pid,1,vec,producer,revision,.9))
            db.close()
            before=path.read_bytes()
            result=audit(path)
            self.assertEqual(before,path.read_bytes())
            self.assertNotIn('private-person-name',str(result))
            self.assertEqual(3,result['current_compatible_candidates'])
            self.assertEqual(1,result['stale_revision_visible_vectors'])
            partition=result['partitions'][0]
            self.assertAlmostEqual(1,partition['within_groups']['median'])
            self.assertAlmostEqual(1,partition['strong_cross_group_pairs'][0]['nearest_top8'])

if __name__=='__main__': unittest.main()
