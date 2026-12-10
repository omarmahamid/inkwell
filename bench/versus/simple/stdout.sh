#!/bin/sh
set -eu

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../../.." && pwd)
ZEROLOG_DIR=${ZEROLOG_DIR:-$HOME/Documents/Github/zerolog}
LINES=${LINES:-20000000}
UNBUFFERED_LINES=${UNBUFFERED_LINES:-2000000}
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

now() {
	perl -MTime::HiRes=time -e 'printf "%.6f", time'
}

through_a_pipe() {
	label=$1; threads=$2; lines=$3; shift 3
	start=$(now)
	counted=$("$@" 2>/dev/null | wc -l | tr -d ' ')
	end=$(now)
	echo "$label $threads $start $end $counted $lines" | awk '{s = $4 - $3; printf "%-20s %2d thread(s)  %6.2f s  %6.2f million lines/s  lines through the pipe: %d %s\n", $1, $2, s, $5 / s / 1e6, $5, ($5 == $6 ? "ok" : "MISMATCH")}'
}

echo "Whole program logging to stdout, read through a pipe by wc -l"
for threads in $THREADS; do
	run=1
	while [ $run -le "$RUNS" ]; do
		through_a_pipe inkwell "$threads" "$LINES" java -cp "$CLASSPATH_JAVA:$WORK/java" Simple "$threads" "$LINES" -
		through_a_pipe zerolog-buffered "$threads" "$LINES" "$WORK/simple-go" "$threads" "$LINES" -
		through_a_pipe zerolog-default "$threads" "$UNBUFFERED_LINES" "$WORK/simple-go" "$threads" "$UNBUFFERED_LINES" - unbuffered
		run=$((run + 1))
	done
done
