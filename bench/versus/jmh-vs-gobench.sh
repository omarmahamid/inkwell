#!/bin/sh
set -eu

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../.." && pwd)
ZEROLOG_DIR=${ZEROLOG_DIR:-$HOME/Documents/Github/zerolog}
THREADS=${THREADS:-"1 4 8"}

WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK/go"

echo "Building..." >&2
(cd "$REPO" && mvn -q -o test-compile dependency:build-classpath -Dmdep.includeScope=test -Dmdep.outputFile="$WORK/classpath" >/dev/null 2>&1) \
	|| (cd "$REPO" && mvn -q test-compile dependency:build-classpath -Dmdep.includeScope=test -Dmdep.outputFile="$WORK/classpath" >/dev/null)
CLASSPATH_JAVA="$REPO/inkwell/target/test-classes:$REPO/inkwell/target/classes:$(cat "$WORK/classpath")"

cp "$HERE/gobench/zerolog_test.go" "$WORK/go/zerolog_test.go"
printf 'module gobench\n\ngo 1.23\n\nrequire github.com/rs/zerolog v0.0.0\n\nreplace github.com/rs/zerolog => %s\n' "$ZEROLOG_DIR" > "$WORK/go/go.mod"
(cd "$WORK/go" && go mod tidy >/dev/null 2>&1)

: > "$WORK/jmh.txt"
for threads in $THREADS; do
	echo "JMH: Inkwell with $threads thread(s)..." >&2
	java -cp "$CLASSPATH_JAVA" org.openjdk.jmh.Main 'inkwell.ZerologComparisonBenchmark' -t "$threads" 2>/dev/null \
		| awk -v t="$threads" '/^ZerologComparisonBenchmark\.infoToAFile/ {print t, $4, $6}' >> "$WORK/jmh.txt"
done

echo "go test -bench: zerolog with $(echo $THREADS | tr ' ' ',') thread(s)..." >&2
(cd "$WORK/go" && go test -run '^$' -bench . -benchtime 1s -count 10 -cpu "$(echo $THREADS | tr ' ' ',')" 2>/dev/null) > "$WORK/go.txt"

echo
echo "Log calls per second to a file (millions)"
echo "Inkwell: JMH, 2 forks x 5 iterations of 1 s, mean and error.  zerolog: go test -bench, 10 runs of 1 s, median and range."
echo
awk -v threads="$THREADS" '
FNR == NR { jmh[$1] = $2 / 1e6; err[$1] = $3 / 1e6; next }
/^Benchmark/ {
	name = $1; cpus = 1
	if (match(name, /-[0-9]+$/)) { cpus = substr(name, RSTART + 1); name = substr(name, 1, RSTART - 1) }
	key = name SUBSEP cpus
	n[key]++; rate[key, n[key]] = 1e3 / $3
}
function stats(key,    c, i, j, t, v) {
	c = n[key]
	for (i = 1; i <= c; i++) v[i] = rate[key, i]
	for (i = 1; i <= c; i++) for (j = i + 1; j <= c; j++) if (v[j] < v[i]) { t = v[i]; v[i] = v[j]; v[j] = t }
	med = c % 2 ? v[(c + 1) / 2] : (v[c / 2] + v[c / 2 + 1]) / 2; lo = v[1]; hi = v[c]
}
END {
	nt = split(threads, thread, " ")
	printf "%-28s", "setup"
	for (t = 1; t <= nt; t++) printf "%24s", thread[t] " thread(s)"
	printf "\n%-28s", "Inkwell (JMH)"
	for (t = 1; t <= nt; t++) printf "%24s", sprintf("%.2f +/- %.2f", jmh[thread[t]], err[thread[t]])
	printf "\n%-28s", "zerolog buffered (go bench)"
	for (t = 1; t <= nt; t++) { stats("BenchmarkZerologBufferedInfoToAFile" SUBSEP thread[t]); buffered[t] = med; printf "%24s", sprintf("%.2f (%.2f-%.2f)", med, lo, hi) }
	printf "\n%-28s", "zerolog default (go bench)"
	for (t = 1; t <= nt; t++) { stats("BenchmarkZerologDefaultInfoToAFile" SUBSEP thread[t]); printf "%24s", sprintf("%.2f (%.2f-%.2f)", med, lo, hi) }
	printf "\n\n%-28s", "Inkwell / zerolog buffered"
	for (t = 1; t <= nt; t++) printf "%24s", sprintf("%.1fx", jmh[thread[t]] / buffered[t])
	printf "\n"
}' "$WORK/jmh.txt" "$WORK/go.txt"
