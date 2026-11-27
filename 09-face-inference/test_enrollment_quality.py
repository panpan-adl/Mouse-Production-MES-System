import unittest
from enrollment_quality import evaluate_metrics, EnrollmentRejected


class EnrollmentQualityTest(unittest.TestCase):
    def test_natural_expression_passes(self):
        evaluate_metrics(5, -5, 3, .1, .2, .3)

    def test_pose_and_extreme_expression_rejected(self):
        for values in [(30,0,0,0,0,0),(0,-30,0,0,0,0),(0,0,25,0,0,0),
                       (0,0,0,.8,0,0),(0,0,0,0,.9,.9),(float('nan'),0,0,0,0,0)]:
            with self.subTest(values=values), self.assertRaises(EnrollmentRejected):
                evaluate_metrics(*values)


if __name__ == '__main__':
    unittest.main()
