#!/bin/sh
set -eu

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../.." && pwd)
ZEROLOG_DIR=${ZEROLOG_DIR:-$HOME/Documents/Github/zerolog}
THREADS=${THREADS:-"1 4"}

if [ -t 1 ]; then
	BOLD=$(printf '\033[1m'); CYAN=$(printf '\033[1;36m'); GREEN=$(printf '\033[1;32m'); YELLOW=$(printf '\033[1;33m'); DIM=$(printf '\033[2m'); RESET=$(printf '\033[0m')
else
	BOLD=; CYAN=; GREEN=; YELLOW=; DIM=; RESET=
fi

section() {
	printf '\n%s== %s ==%s\n' "$CYAN" "$1" "$RESET"
}

[ -f "$ZEROLOG_DIR/go.mod" ] || { echo "zerolog not found at $ZEROLOG_DIR, set ZEROLOG_DIR" >&2; exit 1; }

WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK/go"

printf '%sInkwell (Java) vs zerolog (Go): log calls per second into a file%s\n' "$BOLD" "$RESET"

section "Machine"
echo "CPU:      $(sysctl -n machdep.cpu.brand_string 2>/dev/null || uname -m), $(sysctl -n hw.ncpu 2>/dev/null || nproc) cores"
echo "Java:     $(java -version 2>&1 | head -1)"
echo "Go:       $(go version | cut -d' ' -f3-)"
echo "Inkwell:  $(git -C "$REPO" rev-parse --short HEAD)"
echo "zerolog:  $(git -C "$ZEROLOG_DIR" describe --tags --always 2>/dev/null || echo unknown)"

section "The call each side measures"
printf '%sInkwell, JMH @Benchmark:%s\n' "$BOLD" "$RESET"
grep -n 'this.logger.info' "$REPO/inkwell/src/test/java/inkwell/ZerologComparisonBenchmark.java" | sed 's/^/  ZerologComparisonBenchmark.java:/; s/\t/ /g'
printf '%szerolog, go test -bench with b.RunParallel, 64 KiB bufio.Writer behind zerolog.SyncWriter:%s\n' "$BOLD" "$RESET"
grep -n 'logger.Info()' "$HERE/gobench/zerolog_test.go" | sed 's/^/  zerolog_test.go:/; s/\t/ /g'

section "Building"
(cd "$REPO" && mvn -q -o test-compile dependency:build-classpath -Dmdep.includeScope=test -Dmdep.outputFile="$WORK/classpath" >/dev/null 2>&1) \
	|| (cd "$REPO" && mvn -q test-compile dependency:build-classpath -Dmdep.includeScope=test -Dmdep.outputFile="$WORK/classpath" >/dev/null)
CLASSPATH_JAVA="$REPO/inkwell/target/test-classes:$REPO/inkwell/target/classes:$(cat "$WORK/classpath")"
cp "$HERE/gobench/zerolog_test.go" "$WORK/go/zerolog_test.go"
printf 'module gobench\n\ngo 1.23\n\nrequire github.com/rs/zerolog v0.0.0\n\nreplace github.com/rs/zerolog => %s\n' "$ZEROLOG_DIR" > "$WORK/go/go.mod"
(cd "$WORK/go" && go mod tidy >/dev/null 2>&1 && go test -c -o "$WORK/zerolog.test" >/dev/null)
echo "Inkwell benchmark compiled, zerolog benchmark compiled."

for threads in $THREADS; do
	section "$threads thread(s)"

	printf '%sInkwell%s  JMH, 2 forks x (3 warm-up + 5 measured) x 1 s, %s thread(s)\n' "$BOLD" "$RESET" "$threads"
	java -cp "$CLASSPATH_JAVA" org.openjdk.jmh.Main 'inkwell.ZerologComparisonBenchmark' -t "$threads" 2>/dev/null \
		| tee "$WORK/jmh-$threads.txt" \
		| awk -v dim="$DIM" -v reset="$RESET" '
			/^# Fork:/ { printf "  fork %s of %s\n", $3, $5; fflush() }
			/^# Warmup Iteration/ { n = $4; sub(":", "", n); printf "%s    warm-up %s  %6.2f M calls/s%s\n", dim, n, $5 / 1e6, reset; fflush() }
			/^Iteration/ { n = $2; sub(":", "", n); printf "    measure %s  %6.2f M calls/s\n", n, $3 / 1e6; fflush() }'
	awk '/^ZerologComparisonBenchmark\.infoToAFile/ { print $4, $6 }' "$WORK/jmh-$threads.txt" > "$WORK/inkwell-$threads.txt"

	printf '%szerolog%s  go test -bench, 10 runs x 1 s, -cpu %s\n' "$BOLD" "$RESET" "$threads"
	"$WORK/zerolog.test" -test.run '^$' -test.bench 'Buffered' -test.benchtime 1s -test.count 10 -test.cpu "$threads" 2>/dev/null \
		| tee "$WORK/go-$threads.txt" \
		| awk '/^Benchmark/ { runs++; printf "    run %2d     %6.2f M calls/s\n", runs, 1e3 / $3; fflush() }'
done

section "Result: log calls per second into a file"
printf '%-10s %-22s %-26s %s\n' "threads" "Inkwell (JMH)" "zerolog (go test -bench)" "Inkwell / zerolog"
for threads in $THREADS; do
	awk -v threads="$threads" -v green="$GREEN" -v reset="$RESET" '
		FILENAME ~ /inkwell-/ { ink = $1 / 1e6; err = $2 / 1e6; next }
		/^Benchmark/ { n++; v[n] = 1e3 / $3 }
		END {
			for (i = 1; i <= n; i++) for (j = i + 1; j <= n; j++) if (v[j] < v[i]) { t = v[i]; v[i] = v[j]; v[j] = t }
			med = n % 2 ? v[(n + 1) / 2] : (v[n / 2] + v[n / 2 + 1]) / 2
			printf "%-10s %-22s %-26s %s%.1fx%s\n", threads, sprintf("%.2f M +/- %.2f", ink, err), sprintf("%.2f M (%.2f-%.2f)", med, v[1], v[n]), green, ink / med, reset
		}' "$WORK/inkwell-$threads.txt" "$WORK/go-$threads.txt"
done

printf '\n%sInkwell: JMH mean and 99.9%% error. zerolog: median and range of 10 runs.%s\n' "$DIM" "$RESET"
printf '%sInkwell writes text lines, zerolog JSON lines. Neither side calls fsync. The log file is real and on local disk.%s\n' "$YELLOW" "$RESET"
