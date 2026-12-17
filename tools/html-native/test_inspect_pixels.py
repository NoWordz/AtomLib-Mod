import unittest
import numpy as np
from inspect_pixels import compare, layout_checks


class PixelReportTest(unittest.TestCase):
    def setUp(self):
        self.a = np.full((160, 211, 4), 255, dtype=np.uint8)
        self.b = self.a.copy()

    def test_identical(self):
        result = compare(self.a, self.b, {})
        self.assertTrue(result['exact'])
        self.assertEqual(result['frame']['rgb_ssim'], 1)
        self.assertFalse(any(result['hotspots'].values()))

    def test_crossing_a_grid_boundary_is_localized_despite_high_ssim(self):
        self.b[79:81, 119:121, 1] -= 14
        result = compare(self.a, self.b, {'corner':[116,76,8,8]})
        self.assertGreater(result['frame']['rgb_ssim'], .999)
        self.assertLess(result['regions']['corner']['rgb_ssim'], .999)
        self.assertEqual(result['hotspots']['8'][0]['changed'],4)
        self.assertEqual(result['hotspots']['8'][0]['peak_xy'],[119,79])

    def test_alpha_and_last_pixel(self):
        self.b[-1,-1,3]=0
        result = compare(self.a, self.b, {'dot':[210,159,1,1]})
        self.assertEqual(result['frame']['rgb_ssim'], 1)
        self.assertFalse(result['exact'])
        self.assertIsNone(result['regions']['dot']['rgb_ssim'])
        self.assertEqual(result['hotspots']['24'][0]['peak_xy'],[210,159])

    def test_layout_edges_are_independent_of_larger_differences_elsewhere(self):
        self.b[0:40,0:40]=0
        self.b[76,118:123,0]=0
        report=layout_checks(self.a,self.b,{'tabs':[[115.5,76,35,42],[-4,200,30,20]]})
        self.assertFalse(report['tabs[1]']['visible'])
        edges=report['tabs[0]']['edges']
        self.assertEqual(edges['top']['rect'],[115,76,36,8])
        self.assertEqual(edges['top']['changed'],5)
        self.assertEqual(edges['bottom']['changed'],0)
        with self.assertRaises(ValueError):
            layout_checks(self.a,self.b,{'bad':[[0,0,-1,9]]})

    def test_invalid_comparison(self):
        with self.assertRaises(ValueError): compare(self.a, self.b[:100], {})
        for box in ([0,-1,10,10],[1,1,0,2],[210,159,2,1],[10.,2,4,5]):
            with self.assertRaises(ValueError): compare(self.a,self.b,{'bad':box})


if __name__ == '__main__':
    unittest.main()
