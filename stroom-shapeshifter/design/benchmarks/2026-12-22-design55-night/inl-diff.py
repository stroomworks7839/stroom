#!/usr/bin/env python3
"""Compare two PrintInlining logs: for every Shapeshifter callee, its size and the set of verdicts
C2 gave it, package names stripped (design 55 moved classes between packages). Prints only callees
whose size or verdicts differ, so moved-but-identical methods are silent."""
import re, sys
from collections import defaultdict

LINE = re.compile(r'@ \d+\s+(stroom\.shapeshifter\.\S+?)::(\S+) \((\d+) bytes\)\s+(.*)$')

RENAMES = {
    'Words::assertionHolds': 'Assertions::holds', 'Words::examinesEnd': 'Assertions::examinesEnd',
    'OutputNode$ApplyDirective::mode': 'Instruction$ApplyDirective::mode',
    'OutputNode$ApplyDirective::maxDepth': 'Instruction$ApplyDirective::maxDepth',
    'OutputNode$ApplyDirective::ignoreErrors': 'Instruction$ApplyDirective::ignoreErrors',
}

def verdict(v):
    v = v.strip()
    if '@' in v or 'callee changed' in v or '::' in v: return None   # torn
    if v.startswith('accessor'): return 'inline' 
    if 'too large' in v or 'hot method too big' in v: return 'too-big'
    if v.startswith('inline'): return 'inline'
    if 'not linked' in v or 'not reached' in v or 'no static binding' in v \
            or 'executed <' in v or 'call site not reached' in v: return None  # warm-up noise
    return v.split('(')[0].strip()

def read(path):
    out = defaultdict(lambda: [set(), set()])
    for line in open(path, errors='replace'):
        m = LINE.search(line)
        if not m: continue
        cls = re.sub(r'/0x[0-9a-f]+', '', m.group(1).rsplit('.', 1)[-1])
        key = RENAMES.get(f'{cls}::{m.group(2)}', f'{cls}::{m.group(2)}')
        key = re.sub(r'^NodeTree\$(?!Machine|Ctx|Node\b)', 'Nodes$', key)
        if not re.fullmatch(r'[\w$<>]+::[\w$<>]+', key): continue   # a line torn by another thread
        out[key][0].add(int(m.group(3)))
        v = verdict(m.group(4))
        if v: out[key][1].add(v)
    return out

a, b = read(sys.argv[1]), read(sys.argv[2])
diffs = 0
for k in sorted(set(a) | set(b)):
    if k not in a: print(f'+ {k} {sorted(b[k][0])} {sorted(b[k][1])}'); diffs += 1; continue
    if k not in b: print(f'- {k} {sorted(a[k][0])} {sorted(a[k][1])}'); diffs += 1; continue
    if a[k][0] != b[k][0] or a[k][1] != b[k][1]:
        print(f'~ {k} {sorted(a[k][0])}{sorted(a[k][1])} -> {sorted(b[k][0])}{sorted(b[k][1])}'); diffs += 1
print(f'{diffs} differing of {len(set(a) | set(b))} callees')
