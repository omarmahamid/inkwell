#!/bin/sh
set -eu

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../../.." && pwd)
ZEROLOG_DIR=${ZEROLOG_DIR:-$HOME/Documents/Github/zerolog}
TRACING_DIR=${TRACING_DIR:-$HOME/Documents/Github/tracing}
LINES=${LINES:-20000000}
SLOW_LINES=${SLOW_LINES:-2000000}
THREADS=${THREADS:-"1 4 8"}
RUNS=${RUNS:-3}
TARGETS=${TARGETS:-"file stdout"}

WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK/go" "$WORK/java" "$WORK/rust/src"

echo "Building Inkwell, zerolog and tracing programs..." >&2
(cd "$REPO" && mvn -q -o compile dependency:build-classpath -Dmdep.outputFile="$WORK/classpath" -Dmdep.includeScope=compile >/dev/null 2>&1) \
	|| (cd "$REPO" && mvn -q compile dependency:build-classpath -Dmdep.outputFile="$WORK/classpath" -Dmdep.includeScope=compile >/dev/null)
CLASSPATH_JAVA="$REPO/inkwell/target/classes:$(cat "$WORK/classpath")"
javac -d "$WORK/java" -cp "$CLASSPATH_JAVA" "$HERE/Simple.java"

cp "$HERE/main.go" "$WORK/go/main.go"
printf 'module simple\n\ngo 1.23\n\nrequire github.com/rs/zerolog v0.0.0\n\nreplace github.com/rs/zerolog => %s\n' "$ZEROLOG_DIR" > "$WORK/go/go.mod"
(cd "$WORK/go" && go mod tidy >/dev/null 2>&1 && go build -o "$WORK/zerolog" .)

cp "$HERE/main.rs" "$WORK/rust/src/main.rs"
cat > "$WORK/rust/Cargo.toml" <<TOML
[package]
name = "simple"
version = "0.1.0"
edition = "2021"

[dependencies]
tracing = { path = "$TRACING_DIR/tracing" }
tracing-subscriber = { path = "$TRACING_DIR/tracing-subscriber", default-features = false, features = ["fmt", "std"] }
tracing-appender = { path = "$TRACING_DIR/tracing-appender" }

[profile.release]
lto = true
codegen-units = 1

[workspace]
TOML
(cd "$WORK/rust" && CARGO_TARGET_DIR="$HERE/../../../target/versus-rust" cargo build --release -q 2>/dev/null)
cp "$HERE/../../../target/versus-rust/release/simple" "$WORK/tracing"

INKWELL_LINE='^[0-9]{4}-[0-9]{2}-[0-9]{2} [0-9:,]{12} \[worker-[0-9]+\] INFO  bench\.Orders  - order [0-9]+ placed by alice$'
ZEROLOG_LINE='^\{"level":"info","order":[0-9]+,"user":"alice","time":([0-9]+|"[^"]+"),"message":"order placed"\}$'
TRACING_LINE='^[0-9T:.-]+Z  INFO simple: order placed order=[0-9]+ user="alice"$'

now() {
	perl -MTime::HiRes=time -e 'printf "%.6f", time'
}

command_for() {
	case "$1" in
		inkwell) echo "java -cp $CLASSPATH_JAVA:$WORK/java Simple" ;;
		zerolog-buffered) echo "$WORK/zerolog" ;;
		zerolog-default) echo "$WORK/zerolog" ;;
		tracing-*) echo "$WORK/tracing" ;;
	esac
}

mode_for() {
	case "$1" in
		zerolog-default) echo unbuffered ;;
		tracing-non-blocking) echo non-blocking ;;
		tracing-buffered) echo buffered ;;
		tracing-default) echo default ;;
		*) echo "" ;;
	esac
}

line_pattern_for() {
	case "$1" in
		inkwell) echo "$INKWELL_LINE" ;;
		zerolog-*) echo "$ZEROLOG_LINE" ;;
		tracing-*) echo "$TRACING_LINE" ;;
	esac
}

lines_for() {
	case "$1" in
		*-default) echo "$SLOW_LINES" ;;
		*) echo "$LINES" ;;
	esac
}

measure() {
	setup=$1; target=$2; threads=$3; run=$4
	lines=$(lines_for "$setup")
	program=$(command_for "$setup")
	mode=$(mode_for "$setup")
	start=$(now)
	if [ "$target" = file ]; then
		$program "$threads" "$lines" "$WORK/out.log" $mode >/dev/null 2>&1
		end=$(now)
		counted=$(wc -l < "$WORK/out.log" | tr -d ' ')
		valid=-
		if [ "$run" = 1 ]; then
			valid=$(LC_ALL=C grep -cE "$(line_pattern_for "$setup")" "$WORK/out.log" || true)
		fi
		rm -f "$WORK/out.log"
	else
		counted=$($program "$threads" "$lines" - $mode 2>/dev/null | wc -l | tr -d ' ')
		end=$(now)
		valid=-
	fi
	printf '%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\n' "$target" "$setup" "$threads" "$run" "$start" "$end" "$counted" "$valid" >> "$WORK/results.tsv"
	echo "$target $setup $threads $start $end $counted $lines $valid" | awk '{s = $5 - $4; printf "  %-6s %-22s %d thread(s)  %6.2f M lines/s  %s%s\n", $1, $2, $3, $6 / s / 1e6, ($6 == $7 ? "all lines" : "MISSING LINES"), ($8 == "-" ? "" : ($8 == $7 ? ", every line well formed" : ", MALFORMED LINES")) }' >&2
}

SETUPS="inkwell zerolog-buffered zerolog-default tracing-non-blocking tracing-buffered tracing-default"
: > "$WORK/results.tsv"
for target in $TARGETS; do
	for threads in $THREADS; do
		run=1
		while [ $run -le "$RUNS" ]; do
			for setup in $SETUPS; do
				measure "$setup" "$target" "$threads" "$run"
			done
			run=$((run + 1))
		done
	done
done

echo
echo "Whole program, start to exit: million lines per second (median of $RUNS runs; $LINES lines, $SLOW_LINES for the default setups)"
awk -F'\t' -v targets="$TARGETS" -v threads="$THREADS" -v setups="$SETUPS" '
{ key = $1 SUBSEP $2 SUBSEP $3; n[key]++; v[key, n[key]] = $7 / ($6 - $5) / 1e6 }
function median(key,    c, i, j, t, s) {
	c = n[key]; if (c == 0) return -1
	for (i = 1; i <= c; i++) s[i] = v[key, i]
	for (i = 1; i <= c; i++) for (j = i + 1; j <= c; j++) if (s[j] < s[i]) { t = s[i]; s[i] = s[j]; s[j] = t }
	return c % 2 ? s[(c + 1) / 2] : (s[c / 2] + s[c / 2 + 1]) / 2
}
END {
	nt = split(threads, thread, " "); ns = split(setups, setup, " "); ng = split(targets, target, " ")
	for (g = 1; g <= ng; g++) {
		printf "\n%-24s", "to " target[g]
		for (t = 1; t <= nt; t++) printf "%14s", thread[t] " thread(s)"
		printf "\n"
		for (s = 1; s <= ns; s++) {
			printf "  %-22s", setup[s]
			for (t = 1; t <= nt; t++) printf "%14.2f", median(target[g] SUBSEP setup[s] SUBSEP thread[t])
			printf "\n"
		}
	}
}' "$WORK/results.tsv"
