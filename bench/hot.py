import sys, re, collections
samples = collections.Counter()
by_thread = collections.Counter()
top_by_group = collections.defaultdict(collections.Counter)
thread = None
frames = []
def group(name):
    if name.startswith('w') and name[1:].isdigit():
        return 'callers'
    return name
def flush():
    global frames, thread
    if thread is not None and frames:
        g = group(thread)
        by_thread[g] += 1
        top_by_group[g][frames[0]] += 1
    frames = []
for line in sys.stdin:
    line = line.rstrip()
    if line.startswith('jdk.ExecutionSample'):
        flush(); thread = None
    m = re.search(r'sampledThread = "([^"]+)"', line)
    if m:
        thread = m.group(1)
    m = re.match(r'\s+([\w.$<>/]+(?:\.[\w$<>]+)?)\(.*line: (\d+)', line)
    if m and thread is not None:
        frames.append(f"{m.group(1)}:{m.group(2)}")
flush()
total = sum(by_thread.values())
if total == 0:
    sys.exit(0)
if len(sys.argv) > 1:
    print(f"== native samples ({sys.argv[1]})")
for g, n in by_thread.most_common(6):
    print(f"== {g}: {n} samples ({100*n/total:.0f}%)")
    for f, c in top_by_group[g].most_common(12):
        print(f"   {100*c/n:5.1f}%  {f}")
