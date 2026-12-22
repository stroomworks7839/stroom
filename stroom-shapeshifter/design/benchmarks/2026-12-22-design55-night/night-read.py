#!/usr/bin/env python3
"""Read an interleaved A/B set: <dir>/<tag>-r<round>-<sha>.json. Per row: each side's mean of
per-fork means, the delta B against A, the per-round deltas (their signs are the reading, not the
pooled mean), and the fork spread (max/min of fork means) so bimodal rows show."""
import json, sys, glob, re, statistics as st
from collections import defaultdict
d, tag, a, b = sys.argv[1:5]
rows = defaultdict(lambda: defaultdict(lambda: defaultdict(list)))  # row -> sha -> round -> fork means
mode = {}
for f in glob.glob(f'{d}/{tag}-r*-*.json'):
    m = re.search(rf'{tag}-r(\d+)-(\w+)\.json$', f); r, sha = int(m.group(1)), m.group(2)
    for e in json.load(open(f)):
        p = ','.join(f'{k}={v}' for k, v in sorted(e.get('params', {}).items()))
        row = e['benchmark'].rsplit('.', 1)[-1] + (f' [{p}]' if p else '')
        mode[row] = e['mode']
        for fork in e['primaryMetric']['rawData']:
            rows[row][sha][r].append(st.mean(fork))
print(f'{"row":58} {"A":>10} {"B":>10} {"B/A":>7}  rounds         spreadA spreadB')
for row in sorted(rows):
    s = rows[row]
    if a not in s or b not in s: print(row, 'missing a side'); continue
    fa = [x for r in s[a].values() for x in r]; fb = [x for r in s[b].values() for x in r]
    ma, mb = st.mean(fa), st.mean(fb)
    better = (lambda x, y: y / x) if mode[row] == 'thrpt' else (lambda x, y: x / y)  # >1 is B faster
    per = [better(st.mean(s[a][r]), st.mean(s[b][r])) for r in sorted(set(s[a]) & set(s[b]))]
    sp = lambda v: max(v) / min(v)
    print(f'{row[:58]:58} {ma:10.3f} {mb:10.3f} {better(ma, mb) - 1:+7.1%}  '
          f'{" ".join(f"{x - 1:+.1%}" for x in per):14} {sp(fa):6.2f} {sp(fb):6.2f}')
