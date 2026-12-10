#!/bin/sh
set -eu

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../.." && pwd)
ZEROLOG_DIR=${ZEROLOG_DIR:-$HOME/Documents/Github/zerolog}
LINES=${LINES:-2000000}
WARM_UPS=${WARM_UPS:-1}
RUNS=${RUNS:-3}
THREADS=${THREADS:-"1 4 8"}
SETUPS=${SETUPS:-"inkwell-heap inkwell-mapped zerolog-buffered zerolog-default"}

[ -f "$ZEROLOG_DIR/go.mod" ] || { echo "zerolog not found at $ZEROLOG_DIR, set ZEROLOG_DIR" >&2; exit 1; }

WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK/go" "$WORK/java" "$WORK/data"

echo "Building Inkwell and the two harnesses..." >&2
(cd "$REPO" && mvn -q -o compile dependency:build-classpath -Dmdep.outputFile="$WORK/classpath" -Dmdep.includeScope=compile >/dev/null 2>&1) \
	|| (cd "$REPO" && mvn -q compile dependency:build-classpath -Dmdep.outputFile="$WORK/classpath" -Dmdep.includeScope=compile >/dev/null)
CLASSPATH_JAVA="$REPO/inkwell/target/classes:$(cat "$WORK/classpath")"
javac -d "$WORK/java" -cp "$CLASSPATH_JAVA" "$HERE/Versus.java"

cp "$HERE/main.go" "$WORK/go/main.go"
cat > "$WORK/go/go.mod" <<MOD
module versus

go 1.23

require github.com/rs/zerolog v0.0.0

replace github.com/rs/zerolog => $ZEROLOG_DIR
MOD
(cd "$WORK/go" && go mod tidy >/dev/null 2>&1 && go build -o "$WORK/versus-go" .)

run_one() {
	case "$1" in
		inkwell-*) java -cp "$CLASSPATH_JAVA:$WORK/java" Versus "$1" file "$2" "$LINES" "$WARM_UPS" "$RUNS" "$WORK/data" 2>/dev/null ;;
		*) "$WORK/versus-go" "$1" file "$2" "$LINES" "$WARM_UPS" "$RUNS" "$WORK/data" 2>/dev/null ;;
	esac | grep '^RESULT' >> "$WORK/results.tsv"
	rm -f "$WORK/data"/*.log
}

: > "$WORK/results.tsv"
for threads in $THREADS; do
	for setup in $SETUPS; do
		echo "Running $setup with $threads thread(s)..." >&2
		run_one "$setup" "$threads"
	done
done

echo
echo "Lines per second written to a file (millions), median of $RUNS runs of $LINES lines"
echo
awk -F'\t' -v setups="$SETUPS" -v threads="$THREADS" '
$5 >= 0 {
	key = $2 SUBSEP $4
	count[key]++
	rate[key, count[key]] = $8 / ($7 / 1e9) / 1e6
	if ($11 != "true") failed[key]++
}
function median(key,    n, i, j, t, v) {
	n = count[key]
	if (n == 0) return -1
	for (i = 1; i <= n; i++) v[i] = rate[key, i]
	for (i = 1; i <= n; i++) for (j = i + 1; j <= n; j++) if (v[j] < v[i]) { t = v[i]; v[i] = v[j]; v[j] = t }
	return n % 2 ? v[(n + 1) / 2] : (v[n / 2] + v[n / 2 + 1]) / 2
}
END {
	ns = split(setups, setup, " ")
	nt = split(threads, thread, " ")
	printf "%-20s", "setup"
	for (t = 1; t <= nt; t++) printf "%14s", thread[t] " thread(s)"
	printf "\n"
	for (s = 1; s <= ns; s++) {
		printf "%-20s", setup[s]
		for (t = 1; t <= nt; t++) {
			key = setup[s] SUBSEP thread[t]
			printf "%14.2f", median(key)
			if (failed[key] > 0) bad = bad " " setup[s] "@" thread[t]
		}
		printf "\n"
	}
	if (count["inkwell-heap" SUBSEP thread[1]] > 0 && count["zerolog-buffered" SUBSEP thread[1]] > 0) {
		printf "\n%-20s", "inkwell / zerolog"
		for (t = 1; t <= nt; t++) printf "%13.1fx", median("inkwell-heap" SUBSEP thread[t]) / median("zerolog-buffered" SUBSEP thread[t])
		printf "   (heap ring against buffered)\n"
	}
	if (bad != "") printf "\nOutput check FAILED for:%s\n", bad
	else printf "\nEvery run wrote every line (checked by counting the lines in the file).\n"
}' "$WORK/results.tsv"
