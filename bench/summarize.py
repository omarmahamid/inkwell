import sys, statistics, collections

def parse(path):
    rows = []
    for line in open(path):
        fields = dict(kv.split('=', 1) for kv in line.split() if '=' in kv)
        rows.append(fields)
    return rows

def label(r):
    build = r.get('build', 'main')
    if r['setup'].startswith('Logback'):
        return 'logback ' + r['variant']
    if r['setup'].startswith('Log4j2'):
        return 'log4j2 ' + r['variant']
    return 'inkwell ' + ('' if build == 'main' else build + ' ') + r['variant']

def stat(values, fmt):
    values = sorted(values)
    return f"{fmt(statistics.median(values))} ({fmt(values[0])}-{fmt(values[-1])})"

def main():
    rows = [r for p in sys.argv[1:] for r in parse(p)]
    groups = collections.OrderedDict()
    for r in rows:
        key = (r.get('mode'), r.get('sink'), int(r.get('threads', 0)), label(r))
        groups.setdefault(key, []).append(r)
    mega = lambda v: f"{v/1e6:.2f}M"
    one = lambda v: f"{v:.2f}"
    us = lambda v: f"{v/1e3:.1f}"
    for key in sorted(groups, key=lambda k: (k[0], k[1], k[2], k[3])):
        rs = groups[key]
        ok = [r for r in rs if r.get('gate') == 'PASS']
        bad = len(rs) - len(ok)
        loads = [float(r['load1']) for r in rs if 'load1' in r]
        load = f"{min(loads):.1f}-{max(loads):.1f}" if loads else "?"
        mode, sink, threads, name = key
        if not ok:
            print(f"| {mode} | {sink} | {threads} | {name} | all {len(rs)} runs failed: {set(r.get('gate') for r in rs)} |")
            continue
        if mode == 'throughput':
            cells = [stat([float(r['lines_per_s']) for r in ok], mega), stat([float(r['caller_calls_per_s']) for r in ok], mega),
                     stat([float(r['cpu_s_per_M']) for r in ok], one), stat([float(r['caller_bytes_per_call']) for r in ok], lambda v: f"{v:.0f}"),
                     stat([float(r['process_bytes_per_line']) for r in ok], lambda v: f"{v:.0f}")]
            drops = [int(r['dropped']) for r in ok]
            extra = ""
            if any(drops) and all('sink_lines_at_start' in r for r in ok):
                written = [(int(r['lines']) - int(r['sink_lines_at_start'])) / float(r['seconds']) for r in ok]
                share = [100.0 * int(r['dropped']) / int(r['calls']) for r in ok]
                extra = f" written {stat(written, mega)}/s, dropped {stat(share, lambda v: f'{v:.0f}')}% of calls"
            elif any(drops):
                extra = f" dropped {stat(drops, lambda v: f'{v:.0f}')}"
        else:
            svc = [stat([float(r[k]) for r in ok], us) if all(k in r for r in ok) else '-' for k in ('svc_p50_ns', 'svc_p99_ns', 'svc_p999_ns')]
            cells = [stat([float(r['p50_ns']) for r in ok], us), stat([float(r['p99_ns']) for r in ok], us), stat([float(r['p999_ns']) for r in ok], us)] + svc + [
                     stat([float(r['caller_bytes_per_call']) for r in ok], lambda v: f"{v:.0f}"), stat([float(r['achieved_rate']) for r in ok], lambda v: f"{v/1e3:.0f}k")]
            extra = ""
        if all('backward_share_pct' in r for r in ok):
            cells.append(stat([float(r['backward_share_pct']) for r in ok], lambda v: f"{v:.3f}%") + " / " + stat([float(r['max_backward_ms']) for r in ok], lambda v: f"{v:.0f}"))
        else:
            cells.append('-')
        fails = f" FAILED {bad}" if bad else ""
        print(f"| {mode} | {sink} | {threads} | {name} | " + " | ".join(cells) + f" | n={len(ok)}{fails}{extra} | {load} |")

main()
