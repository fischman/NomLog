"""Tests of build.py's text parsing: python -I -m unittest discover -s fooddb (stdlib only)."""
import unittest

from build import SERVING_MARK, basis_of, mislabelled_unit, package_size, serving_basis, serving_words, wanted_code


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


class ServingBasis(unittest.TestCase):
    def test_amount_equal_to_quantity(self):
        self.assertEqual(serving_basis('1 serving (8 fl oz)', 236.588), 'ml')
        self.assertEqual(serving_basis('1 L', 1000), 'ml')
        self.assertEqual(serving_basis('28 g (180 mL)', 180), 'ml')
        self.assertEqual(serving_basis('240 ml (71 g)', 71), 'g')
        self.assertEqual(serving_basis('0.5 PACKET (MAKES 8 fl oz PREPARED) (2 g)', 240), 'ml')
        self.assertEqual(serving_basis('1 TEA BAG (MAKES 8 fl oz PREPARED) (1.7 g)', 1.7), 'g')
        self.assertEqual(serving_basis('3 TBSP MIS, MAKES 12 oz (360 ml) PREPARED (27 g)', 340.1942775), 'g')

    def test_no_amount_equal(self):
        self.assertEqual(serving_basis('1 cup', 240), 'g')
        self.assertEqual(serving_basis('1 bottle (12 fl oz)', 100), 'ml')
        self.assertEqual(serving_basis(None, 30), 'g')
        # Both amounts equal: 0.3 ml and 0.3 g; text names both kinds.
        self.assertEqual(serving_basis('0.3 ml (0.3 g)', 0.3), 'g')


class WantedCode(unittest.TestCase):
    def test_codes(self):
        self.assertTrue(wanted_code('0016000275287'))  # US
        self.assertTrue(wanted_code('0269340712497'))  # in-store UPC-A
        self.assertTrue(wanted_code('2093840012345'))  # in-store EAN-13
        self.assertFalse(wanted_code('3017620422003'))  # France
        self.assertFalse(wanted_code('123'))


class ServingWords(unittest.TestCase):
    def test_words(self):
        m = SERVING_MARK
        self.assertEqual(serving_words('1 MEDIUM CARROT'), m + 'medium ' + m + 'carrot')
        self.assertEqual(serving_words('1 medium carrot 7" long 1.25 dia'), ' '.join(m + w for w in ('medium', 'carrot', 'long', 'dia')))
        self.assertEqual(serving_words('2 cups (85g), 2 bowls'), m + '85g ' + m + 'bowls')
        self.assertIsNone(serving_words('1.5 (30)'))
        self.assertEqual(serving_words('1 oz (28 g)'), None)
        self.assertEqual(serving_words('12 fl oz can'), None)
        self.assertEqual(serving_words('1 Cup (2 Tablespoons) sliced'), m + 'sliced')
        self.assertIsNone(serving_words(None))


class MislabelledUnit(unittest.TestCase):
    def test_kind_from_package_then_household(self):
        self.assertEqual(mislabelled_unit(74, '2.6 oz/74 g', '1 POUCH'), 'g')
        self.assertEqual(mislabelled_unit(240, '59 fl oz/1.8 Quart/1.75 L', '8 fl oz'), 'ml')
        self.assertEqual(mislabelled_unit(15, '', '1 Tbsp (15 ml)'), 'ml')

    def test_unknown_kind(self):
        self.assertIsNone(mislabelled_unit(56, '6 oz', '2 slices'))  # a plain oz is weight or volume
        self.assertIsNone(mislabelled_unit(28, '', ''))

    def test_contradicted(self):
        self.assertIsNone(mislabelled_unit(30, '16 oz/454 g', '1 cup (85 g)'))  # the text says another weight
        self.assertIsNone(mislabelled_unit(500, '1.59 oz/45 g', '1 BAR'))  # more than the package holds
        self.assertEqual(mislabelled_unit(45, '1.59 oz/45 g', '1 BAR'), 'g')


class PackageSize(unittest.TestCase):
    def test_sizes(self):
        self.assertEqual(package_size('24 oz/680 g', 'g'), 680)
        self.assertAlmostEqual(package_size('24 oz', 'g'), 680.388, places=2)
        self.assertEqual(package_size('59 fl oz/1.8 Quart/1.75 L', 'ml'), 1750)
        self.assertEqual(package_size('12 fl oz (355 mL)', 'ml'), 355)
        self.assertEqual(package_size('500g', 'g'), 500)

    def test_none(self):
        self.assertIsNone(package_size('', 'g'))
        self.assertIsNone(package_size(None, 'g'))
        self.assertIsNone(package_size('24 oz', 'ml'))  # a plain oz is weight
        self.assertIsNone(package_size('6 x 12 oz', 'g'))
        self.assertIsNone(package_size('12 ct, 1.5 oz', 'g'))
        self.assertIsNone(package_size('1 lb 4 oz (567 g)', 'g'))  # amounts that disagree
        self.assertIsNone(package_size('family size', 'g'))


if __name__ == '__main__':
    unittest.main()
