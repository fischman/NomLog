"""Tests of build.py's text parsing: python -I -m unittest discover -s fooddb (stdlib only)."""
import unittest

from build import basis_of


class BasisOf(unittest.TestCase):
    def test_weight(self):
        for t in ('1 kg', '500gr', '16 oz (454 g)', '2 lb', '1.5 lbs', '3 pounds', '250 mg'):
            self.assertEqual(basis_of(t), 'g', t)

    def test_volume(self):
        for t in ('2x330ml', '12 fl oz (355 mL)', '33cl', '1,5 l', '1.5 Ltr', '12 FL. OZ.', '12floz', '1 liter'):
            self.assertEqual(basis_of(t), 'ml', t)

    def test_unknown(self):
        for t in ('16 oz', '100 g / 95 ml', '1 lemon', '4 large', '', ' | '):
            self.assertIsNone(basis_of(t), t)


if __name__ == '__main__':
    unittest.main()
