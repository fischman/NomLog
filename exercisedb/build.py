#!/usr/bin/env python3
"""
Builds the app's table of activities and their MET values (app/src/main/assets/compendium.tsv) from the 2024 Adult
Compendium of Physical Activities (pacompendium.com): one page per major heading, each an HTML table of activity
code, MET value and description.

Terms (pacompendium.com, "Using the Compendium", read 2026-12-13): "The Adult, Older Adult, and Wheelchair
Compendia are free to use for commercial purposes." "Please do not change MET values or combine activities with
different MET levels." "Please cite the Compendium website or publication(s)." The app cites it on its About screen.

Citation: Herrmann SD, Willis EA, Ainsworth BE, et al. 2024 Adult Compendium of Physical Activities: A third update
of the energy costs of human activities. Journal of Sport and Health Science, 2024;13(1):6-12.

The site's PDF of the same table (1_2024-adult-compendium_1_2024.pdf) was checked against these pages on 2026-12-13:
its text wraps long descriptions around their codes, so the pages are the easier source.

Standard library only. Usage: python3 build.py [out.tsv]
"""
import html
import re
import sys
import urllib.request

SITE = 'https://pacompendium.com/'
HEADINGS = {
    'bicycling': 'Bicycling', 'conditioning-exercise': 'Conditioning Exercise', 'dancing': 'Dancing',
    'fishing-hunting': 'Fishing & Hunting', 'home-activities': 'Home Activities', 'home-repair': 'Home Repair',
    'inactivity': 'Inactivity', 'lawn-garden': 'Lawn & Garden', 'miscellaneous': 'Miscellaneous',
    'music-playing': 'Music Playing', 'occupation': 'Occupation', 'religious-activities': 'Religious Activities',
    'running': 'Running', 'self-care': 'Self Care', 'sexual-activity': 'Sexual Activity', 'sports': 'Sports',
    'transportation': 'Transportation', 'video-games': 'Video Games', 'volunteer-activities': 'Volunteer Activities',
    'walking': 'Walking', 'water-activities': 'Water Activities', 'winter-activities': 'Winter Activities',
}


def cells(row):
    return [' '.join(html.unescape(re.sub(r'<[^>]+>', ' ', c)).split()) for c in re.findall(r'<t[dh][^>]*>(.*?)</t[dh]>', row, re.S)]


def rows(slug):
    req = urllib.request.Request(SITE + slug + '/', headers={'User-Agent': 'exercisedb-build'})
    page = urllib.request.urlopen(req, timeout=60).read().decode('utf-8')
    out = []
    for r in re.findall(r'<tr[^>]*>(.*?)</tr>', page, re.S):
        c = cells(r)
        if len(c) == 3 and re.fullmatch(r'\d{5}', c[0]):
            assert re.fullmatch(r'\d+(\.\d+)?', c[1]), (slug, c)
            out.append((c[0], c[1], c[2]))
        elif c and c[0] != 'Specific Activity Code':
            sys.exit(f'{slug}: unexpected row {c}')
    if not out:
        sys.exit(f'{slug}: no rows')
    return out


def main():
    path = sys.argv[1] if len(sys.argv) > 1 else 'app/src/main/assets/compendium.tsv'
    seen = set()
    lines = []
    for slug, heading in HEADINGS.items():
        for code, met, desc in rows(slug):
            assert code not in seen, code
            seen.add(code)
            line = f'{code}\t{met}\t{heading}\t{desc}'
            # Exactly the 4 fields: no field holds a tab or a line break.
            assert line.count('\t') == 3 and '\n' not in line and '\r' not in line, line
            lines.append(line)
    lines.sort()
    with open(path, 'w', encoding='utf-8') as f:
        f.write('code\tmet\theading\tdescription\n' + '\n'.join(lines) + '\n')
    print(f'{len(lines)} activities -> {path}')


if __name__ == '__main__':
    main()
