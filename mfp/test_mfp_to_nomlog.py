"""Tests of mfp_to_nomlog. Run from this directory: python3 -I -m unittest discover -s ."""

import json
import os
import tempfile
import unittest
import zipfile

from mfp_to_nomlog import mfp_to_nomlog

HERE = os.path.dirname(os.path.abspath(__file__))
TESTDATA = os.path.join(HERE, 'testdata')
SAMPLE = os.path.join(TESTDATA, 'Nutrition-Summary-2026-01-01-to-2026-01-03.csv')
EXERCISE = os.path.join(TESTDATA, 'Exercise-Summary-2026-01-01-to-2026-01-03.csv')
# The app's DbTest imports this; it must be mfp_to_nomlog(TESTDATA). Rewrite it with
#   python3 mfp_to_nomlog.py testdata ../app/src/test/resources/mfp-import.json
FIXTURE = os.path.join(HERE, '..', 'app', 'src', 'test', 'resources', 'mfp-import.json')


class MfpToNomlogTest(unittest.TestCase):
    def test_sample(self):
        out = mfp_to_nomlog(SAMPLE)
        self.assertEqual((out['format'], out['version']), ('nomlog', 4))
        (food,) = out['tables']['food']
        self.assertEqual((food['name'], food['custom'], food['hidden']), ('MyFitnessPal', 1, 1))
        entries = out['tables']['entry']
        # The two Snacks rows are summed; the all-zero Dinner is left out.
        self.assertEqual([(e['date'], e['meal']) for e in entries], [('2026-01-01', 0), ('2026-01-01', 3), ('2026-01-03', 1)])
        self.assertTrue(all(e['food_id'] == food['id'] and e['servings'] == 1.0 for e in entries))
        self.assertEqual(
            entries[0]['per'],
            'kcal=300.0;carb=40.0;fat=10.0;protein=15.0;sodium=400.0;sat_fat=2.0;trans_fat=0.0;poly_fat=1.0;'
            'mono_fat=3.0;cholesterol=20.0;fiber=5.0;sugars=12.0',
        )
        self.assertIn('kcal=200.0;', entries[1]['per'])
        self.assertTrue(entries[1]['per'].endswith(';fiber=2.0;sugars=8.0;potassium=300.0'))
        self.assertNotIn('exercise', out['tables'])

    def test_exercise(self):
        out = mfp_to_nomlog(EXERCISE)
        self.assertEqual(list(out['tables']), ['exercise'])
        walk = 'Walking, 3.5 mph, brisk pace'
        # The two alike walks are summed; merge import would take them for one.
        self.assertEqual(
            [(e['date'], e['name'], e['category'], e['minutes'], e['kcal'], e['steps']) for e in out['tables']['exercise']],
            [
                ('2026-01-01', walk, 0, 12.0, 120.0, 0),
                ('2026-01-01', walk, 0, 60.0, 600.0, 0),
                ('2026-01-02', 'Bench Press', 1, 0.0, 0.0, 0),
                ('2026-01-03', 'Steps', 0, 0.0, 250.0, 6000),
            ],
        )
        self.assertTrue(all(e['source'] == 'MyFitnessPal' for e in out['tables']['exercise']))
        with tempfile.TemporaryDirectory() as d:
            p = os.path.join(d, os.path.basename(EXERCISE))
            with open(EXERCISE) as f, open(p, 'w') as g:
                g.write(f.read().replace(',Strength,', ',Yoga,'))
            with self.assertRaisesRegex(ValueError, 'Yoga'):
                mfp_to_nomlog(p)

    def test_before_and_zip(self):
        with tempfile.TemporaryDirectory() as d:
            z = os.path.join(d, 'export.zip')
            with zipfile.ZipFile(z, 'w') as w:
                w.write(SAMPLE, os.path.basename(SAMPLE))
                w.write(EXERCISE, os.path.basename(EXERCISE))
                w.writestr('Measurement-Summary-2026-01-01-to-2026-01-03.csv', 'Date,Body Fat %,Weight\n')
            out = mfp_to_nomlog(z, before='2026-01-03')
            self.assertEqual(out, mfp_to_nomlog(TESTDATA, before='2026-01-03'))
        self.assertEqual({e['date'] for e in out['tables']['entry']}, {'2026-01-01'})
        self.assertEqual({e['date'] for e in out['tables']['exercise']}, {'2026-01-01', '2026-01-02'})

    def test_meal_names(self):
        with tempfile.TemporaryDirectory() as d:
            with open(SAMPLE) as f, open(os.path.join(d, os.path.basename(SAMPLE)), 'w') as g:
                g.write(f.read().replace(',Lunch,', ',Elevenses,'))
            with self.assertRaisesRegex(ValueError, 'Elevenses'):
                mfp_to_nomlog(d)
            out = mfp_to_nomlog(d, meals={'Elevenses': 1})
        self.assertEqual(out['tables']['entry'][-1]['meal'], 1)

    def test_fixture_is_current(self):
        with open(FIXTURE) as f:
            self.assertEqual(json.load(f), mfp_to_nomlog(TESTDATA))


if __name__ == '__main__':
    unittest.main()
