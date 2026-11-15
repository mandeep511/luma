"""Behavior checks for diagnostic math. No model/device dependency."""
import importlib.util
from pathlib import Path
import tempfile
import unittest
import json

import numpy as np

spec = importlib.util.spec_from_file_location("forensics", Path(__file__).with_name("forensics.py"))
f = importlib.util.module_from_spec(spec)
spec.loader.exec_module(f)

class ForensicsTest(unittest.TestCase):
    def test_reversed_top10_does_not_imply_matching_rank(self):
        result=f.agreement(list(range(10)),list(reversed(range(10))))
        self.assertEqual(1,result['overlap_at_10'])
        self.assertEqual(0,result['overlap_at_1'])
        self.assertEqual(-1,result['spearman'])

    def test_retrieval_detects_image_permutation_while_top10_is_one(self):
        images={i:np.eye(3)[i] for i in range(3)}
        shifted={i:np.eye(3)[(i+1)%3] for i in range(3)}
        result=f.retrieval(images,shifted,{'a':np.eye(3)[0]},{'a':np.eye(3)[0]})
        self.assertEqual(0,result['cross_space_cpu_text_gpu_images']['overlap_at_1']['mean'])
        self.assertEqual(1,result['cross_space_cpu_text_gpu_images']['overlap_at_10']['mean'])

    def test_vector_comparison_normalizes_only_analysis_not_reported_norms(self):
        result=f.compare_vectors({1:np.array([2.,0.]),2:np.array([0.,2.])},{1:np.array([3.,0.]),2:np.array([0.,3.])})
        self.assertEqual(1,result['cosine_min'])
        self.assertEqual([2,2],result['norms_at_dump_boundary']['reference'])
        self.assertEqual([3,3],result['norms_at_dump_boundary']['candidate'])
        self.assertEqual(0,result['dimensions']['all_moved'])

    def test_zero_and_nonmatching_vectors_fail_loudly(self):
        with self.assertRaises(ValueError): f.unit(np.zeros(3))
        with self.assertRaises(ValueError): f.compare_vectors({1:np.ones(3)},{2:np.ones(3)})
        with self.assertRaises(ValueError): f.agreement([1,2],[1,3])

    def test_sign_reversal_and_permutation_are_detected(self):
        x={1:np.array([1.,2.,3.]),2:np.array([4.,2.,1.]),3:np.array([2.,5.,1.])}
        y={k:v[[1,2,0]]*np.array([-1.,1.,1.]) for k,v in x.items()}
        result=f.compare_vectors(x,y)
        self.assertEqual([0],result['signs']['axes_reversed_for_every_asset'])
        self.assertEqual(0,result['axis_diagnostic']['identity_nearest_axis_count'])
        self.assertLess(result['axis_diagnostic']['best_signed_permutation_max_column_residual_l2'],1e-7)

    def test_neighbours_exclude_self_and_clusters_agree_for_equal_spaces(self):
        x={1:np.array([1.,0.]),2:np.array([1.,.1]),3:np.array([0.,1.])}
        result=f.neighbours(x,x)
        self.assertEqual(1,result['summary']['overlap_at_1']['mean'])
        for row in result['per_asset']: self.assertNotIn(row['id'],row['cpu_top3'])
        self.assertEqual(result['single_linkage_clusters']['2']['cpu'],result['single_linkage_clusters']['2']['gpu'])

    def test_failed_cpu_dump_is_not_a_successful_repeat(self):
        with tempfile.TemporaryDirectory(dir=Path(__file__).parent) as td:
            p=Path(td)/'failed.json'
            p.write_text(json.dumps([{'image_id':1,'error':'not prepared'}]))
            result=f.repeat({1:np.ones(3)},f.load(p,'images','vector'))
        self.assertEqual('UNMEASURED',result['status'])

if __name__=='__main__': unittest.main()
