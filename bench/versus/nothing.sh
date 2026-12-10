#!/bin/sh
set -eu

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../.." && pwd)
ZEROLOG_DIR=${ZEROLOG_DIR:-$HOME/Documents/Github/zerolog}
THREADS=${THREADS:-"1 4 8"}
CPUS=$(echo $THREADS | tr ' ' ',')

WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK/go"

echo "Building..." >&2
(cd "$REPO" && mvn -q -o test-compile dependency:build-classpath -Dmdep.includeScope=test -Dmdep.outputFile="$WORK/classpath" >/dev/null 2>&1) \
	|| (cd "$REPO" && mvn -q test-compile dependency:build-classpath -Dmdep.includeScope=test -Dmdep.outputFile="$WORK/classpath" >/dev/null)
CLASSPATH_JAVA="$REPO/inkwell/target/test-classes:$REPO/inkwell/target/classes:$(cat "$WORK/classpath")"
cp "$HERE/gobench/zerolog_test.go" "$HERE/gobench/nothing_test.go" "$WORK/go/"
printf 'module gobench\n\ngo 1.23\n\nrequire github.com/rs/zerolog v0.0.0\n\nreplace github.com/rs/zerolog => %s\n' "$ZEROLOG_DIR" > "$WORK/go/go.mod"
(cd "$WORK/go" && go mod tidy >/dev/null 2>&1 && go test -c -o "$WORK/gobench.test" >/dev/null)
(cd "$ZEROLOG_DIR" && go test -c -o "$WORK/zerolog-own.test" . >/dev/null)

: > "$WORK/jmh.txt"
for threads in $THREADS; do
	echo "JMH: Inkwell with $threads thread(s)..." >&2
	java -cp "$CLASSPATH_JAVA" org.openjdk.jmh.Main 'inkwell.InkwellToNothingBenchmark' -t "$threads" 2>/dev/null \
		| awk -v t="$threads" '/^InkwellToNothingBenchmark\./ { sub("InkwellToNothingBenchmark.", "", $1); print "inkwell-" $1, t, 1e9 / $4 }' >> "$WORK/jmh.txt"
done

echo "go test -bench: zerolog with $CPUS goroutine(s)..." >&2
"$WORK/gobench.test" -test.run '^$' -test.bench 'Nothing|BelowTheLevel' -test.benchtime 1s -test.count 5 -test.cpu "$CPUS" > "$WORK/go.txt" 2>/dev/null
echo "go test -bench: zerolog's own README benchmarks, $CPUS goroutine(s)..." >&2
(cd "$ZEROLOG_DIR" && "$WORK/zerolog-own.test" -test.run '^$' -test.bench '^Benchmark(Info|Disabled)$' -test.benchtime 1s -test.count 5 -test.cpu "$CPUS") >> "$WORK/go.txt" 2>/dev/null

awk '/^Benchmark/ {
	name = $1; cpus = 1
	if (match(name, /-[0-9]+$/)) { cpus = substr(name, RSTART + 1); name = substr(name, 1, RSTART - 1) }
	print name, cpus, $3
}' "$WORK/go.txt" >> "$WORK/jmh.txt"

echo
echo "Nanoseconds per call, both writing to nothing (lower is better)"
echo "Inkwell: JMH mean, 2 forks x 5 iterations. zerolog: go test -bench median of 5 runs. Parallel runs report wall time / total calls."
echo
awk -v threads="$THREADS" '
{ key = $1 SUBSEP $2; n[key]++; v[key, n[key]] = $3 }
function median(key,    c, i, j, t, s) {
	c = n[key]; if (c == 0) return -1
	for (i = 1; i <= c; i++) s[i] = v[key, i]
	for (i = 1; i <= c; i++) for (j = i + 1; j <= c; j++) if (s[j] < s[i]) { t = s[i]; s[i] = s[j]; s[j] = t }
	return c % 2 ? s[(c + 1) / 2] : (s[c / 2] + s[c / 2 + 1]) / 2
}
function row(label, name,    t) {
	printf "%-52s", label
	for (t = 1; t <= nt; t++) printf "%16s", sprintf("%.1f ns", median(name SUBSEP thread[t]))
	printf "\n"
}
END {
	nt = split(threads, thread, " ")
	printf "%-52s", "INFO, line with timestamp + order + user"
	for (t = 1; t <= nt; t++) printf "%16s", thread[t] " thread(s)"
	printf "\n"
	row("  Inkwell", "inkwell-infoToNothing")
	row("  zerolog", "BenchmarkZerologInfoToNothing")
	printf "\n%-52s\n", "INFO, zerolog README shape (no timestamp, message only)"
	row("  zerolog BenchmarkInfo", "BenchmarkInfo")
	printf "\n%-52s\n", "DEBUG with the level at INFO (call is skipped)"
	row("  Inkwell", "inkwell-debugBelowTheLevel")
	row("  zerolog", "BenchmarkZerologDebugBelowTheLevel")
	row("  zerolog BenchmarkDisabled (README)", "BenchmarkDisabled")
}' "$WORK/jmh.txt"
