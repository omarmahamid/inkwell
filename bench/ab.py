import sys, itertools, statistics, collections

def parse(path):
    for line in open(path):
        fields = dict(kv.split('=', 1) for kv in line.split() if '=' in kv)
        if 'setup' in fields:
            yield fields

def label(r):
    build = r.get('build', 'main')
    name = r['setup'].replace('Setup', '').lower()
    return f"{name} {'' if build == 'main' else build + ' '}{r['variant']}"

def p_two_sided(a, b):
    observed = sum(1 for x in a for y in b if x < y) + 0.5 * sum(1 for x in a for y in b if x == y)
    pooled = a + b
    extreme = 0
    total = 0
    centre = len(a) * len(b) / 2
    for picked in itertools.combinations(range(len(pooled)), len(a)):
        xs = [pooled[i] for i in picked]
        ys = [pooled[i] for i in range(len(pooled)) if i not in picked]
        u = sum(1 for x in xs for y in ys if x < y) + 0.5 * sum(1 for x in xs for y in ys if x == y)
        total += 1
        if abs(u - centre) >= abs(observed - centre) - 1e-9:
            extreme += 1
    return extreme / total

def main():
    path, metric = sys.argv[1], (sys.argv[2] if len(sys.argv) > 2 else 'lines_per_s')
    fmt = (lambda v: f'{v/1e6:.2f}M') if metric == 'lines_per_s' else (lambda v: f'{v:.4g}')
    groups = collections.defaultdict(lambda: collections.defaultdict(list))
    failed = collections.Counter()
    for r in parse(path):
        key = (r.get('sink'), int(r.get('threads', 0)))
        if r.get('gate') != 'PASS':
            failed[(key, label(r))] += 1
            continue
        groups[key][label(r)].append(r)
    for key in sorted(groups):
        names = sorted(groups[key])
        for x, y in itertools.combinations(names, 2):
            a = [float(r[metric]) for r in groups[key][x]]
            b = [float(r[metric]) for r in groups[key][y]]
            if len(a) < 2 or len(b) < 2:
                print(f"{key[0]} {key[1]:>2} | {x} n={len(a)} vs {y} n={len(b)}: INCONCLUSIVE, too few passing runs")
                continue
            ma, mb = statistics.median(a), statistics.median(b)
            p = p_two_sided(a, b)
            verdict = 'noise' if p > 0.05 else (f"{y} higher" if mb > ma else f"{x} higher")
            order = lambda rs: f"{statistics.median(float(r['backward_share_pct']) for r in rs):.4f}%/{statistics.median(float(r['max_backward_ms']) for r in rs):.0f}ms"
            fails = f" failed {failed[(key, x)]}/{failed[(key, y)]}" if failed[(key, x)] or failed[(key, y)] else ""
            print(f"{key[0]} {key[1]:>2} | {x} {fmt(ma)} ({fmt(min(a))}-{fmt(max(a))}) n={len(a)} order {order(groups[key][x])}"
                  f" | {y} {fmt(mb)} ({fmt(min(b))}-{fmt(max(b))}) n={len(b)} order {order(groups[key][y])}"
                  f" | {(100*(mb/ma-1) if ma else 0):+.0f}% p={p:.3f} {verdict}{fails}")

main()
