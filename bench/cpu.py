import sys, re, collections, os
cores = os.cpu_count()
threads = collections.defaultdict(lambda: [0.0, 0.0, 0])
machine = []
event = None
fields = {}
def flush():
    if event == 'jdk.ThreadCPULoad' and 'eventThread' in fields:
        name = fields['eventThread']
        group = 'callers' if re.fullmatch(r'w\d+', name) else name
        t = threads[group]
        t[0] += fields.get('user', 0.0); t[1] += fields.get('system', 0.0); t[2] += 1
    elif event == 'jdk.CPULoad':
        machine.append((fields.get('jvmUser', 0.0), fields.get('jvmSystem', 0.0), fields.get('machineTotal', 0.0)))
for line in sys.stdin:
    m = re.match(r'^(jdk\.\w+) \{', line)
    if m:
        flush(); event = m.group(1); fields = {}; continue
    m = re.match(r'\s+(\w+) = "?([^"(]+?)"?(?: \(.*)?$', line.rstrip())
    if m:
        key, value = m.group(1), m.group(2).strip()
        if value.endswith('%'):
            fields[key] = float(value[:-1]) / 100.0
        else:
            fields[key] = value
flush()
busy = [m for m in machine if m[0] + m[1] > 0.02]
if busy:
    n = len(busy)
    u = sum(m[0] for m in busy) / n; s = sum(m[1] for m in busy) / n; t = sum(m[2] for m in busy) / n
    print(f"== JVM CPU over {n} busy 100 ms samples, in cores of {cores}: user {u*cores:.2f}, system {s*cores:.2f}, machine total {t*cores:.2f}")
print("== CPU seconds per thread group (sum of load x cores x 0.1 s): user / system")
rows = sorted(((u + s, g, u, s, n) for g, (u, s, n) in threads.items() if n), reverse=True)
for total, g, u, s, n in rows[:8]:
    print(f"   {g}: user {u*cores*0.1:.2f} s, system {s*cores*0.1:.2f} s, {n} samples")
