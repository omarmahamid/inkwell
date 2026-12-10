#!/bin/sh
set -eu

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../../.." && pwd)
ZEROLOG_DIR=${ZEROLOG_DIR:-$HOME/Documents/Github/zerolog}
LINES=${LINES:-20000000}
THREADS=${THREADS:-"1 4 8"}
RUNS=${RUNS:-3}

WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK/go" "$WORK/java"

(cd "$REPO" && mvn -q -o compile dependency:build-classpath -Dmdep.outputFile="$WORK/classpath" -Dmdep.includeScope=compile >/dev/null 2>&1) \
	|| (cd "$REPO" && mvn -q compile dependency:build-classpath -Dmdep.outputFile="$WORK/classpath" -Dmdep.includeScope=compile >/dev/null)
CLASSPATH_JAVA="$REPO/inkwell/target/classes:$(cat "$WORK/classpath")"
javac -d "$WORK/java" -cp "$CLASSPATH_JAVA" "$HERE/Simple.java"

cp "$HERE/main.go" "$WORK/go/main.go"
printf 'module simple\n\ngo 1.23\n\nrequire github.com/rs/zerolog v0.0.0\n\nreplace github.com/rs/zerolog => %s\n' "$ZEROLOG_DIR" > "$WORK/go/go.mod"
(cd "$WORK/go" && go mod tidy >/dev/null 2>&1 && go build -o "$WORK/simple-go" .)

seconds_of() {
	start=$(perl -MTime::HiRes=time -e 'printf "%.6f", time')
	"$@" >/dev/null 2>&1
	end=$(perl -MTime::HiRes=time -e 'printf "%.6f", time')
	echo "$start $end" | awk '{printf "%.3f", $2 - $1}'
}

report() {
	lines=$(wc -l < "$3" | tr -d ' ')
	echo "$1 $2 $4 $lines" | awk -v want="$LINES" '{printf "%-8s %2d thread(s)  %6.2f s  %6.2f million lines/s  lines in file: %d %s\n", $1, $2, $3, $4 / $3 / 1e6, $4, ($4 == want ? "ok" : "MISMATCH")}'
	rm -f "$3"
}

echo "Whole program, start to exit, logging $LINES lines to a file"
for threads in $THREADS; do
	run=1
	while [ $run -le "$RUNS" ]; do
		report inkwell "$threads" "$WORK/inkwell.log" "$(seconds_of java -cp "$CLASSPATH_JAVA:$WORK/java" Simple "$threads" "$LINES" "$WORK/inkwell.log")"
		report zerolog "$threads" "$WORK/zerolog.log" "$(seconds_of "$WORK/simple-go" "$threads" "$LINES" "$WORK/zerolog.log")"
		run=$((run + 1))
	done
done
