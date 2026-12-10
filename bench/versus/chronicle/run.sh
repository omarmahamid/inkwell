#!/bin/sh
set -eu

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../../.." && pwd)
THREADS=${THREADS-"1 4 8"}
LOGGERS=${LOGGERS:-"inkwell-heap,inkwell-mapped,chronicle,chronicle-appender-per-thread"}
LOGS=${LOGS:-$REPO/target/versus-chronicle}
RESULTS=$HERE/target/results

CHRONICLE_FLAGS="--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED
--add-exports=java.base/jdk.internal.ref=ALL-UNNAMED
--add-exports=java.base/jdk.internal.util=ALL-UNNAMED
--add-exports=java.base/sun.nio.ch=ALL-UNNAMED
--add-exports=jdk.compiler/com.sun.tools.javac.file=ALL-UNNAMED
--add-exports=jdk.unsupported/sun.misc=ALL-UNNAMED
--add-opens=java.base/java.io=ALL-UNNAMED
--add-opens=java.base/java.lang.reflect=ALL-UNNAMED
--add-opens=java.base/java.lang=ALL-UNNAMED
--add-opens=java.base/java.nio.channels.spi=ALL-UNNAMED
--add-opens=java.base/java.util=ALL-UNNAMED
--add-opens=jdk.compiler/com.sun.tools.javac=ALL-UNNAMED
--enable-native-access=ALL-UNNAMED
--sun-misc-unsafe-memory-access=allow
-Dchronicle.analytics.disable=true
-Dchronicle.announcer.disable=true"
FLAGS=$(echo $CHRONICLE_FLAGS)

echo "Building..." >&2
(cd "$REPO" && mvn -q compile >/dev/null)
(cd "$HERE" && mvn -q compile dependency:build-classpath -Dmdep.outputFile=target/classpath >/dev/null)
CP="$HERE/target/classes:$REPO/inkwell/target/classes:$(cat "$HERE/target/classpath")"

rm -rf "$LOGS"
mkdir -p "$LOGS" "$RESULTS"
trap 'rm -rf "$LOGS"' EXIT

echo "Checking that every line lands: 4 threads x 250,000 lines each..." >&2
for logger in inkwell-heap inkwell-mapped chronicle chronicle-appender-per-thread; do
	java $FLAGS -cp "$CP" versus.WriteLines "$logger" "$LOGS/check-$logger" 4 250000 >/dev/null 2>&1
done
for logger in inkwell-heap inkwell-mapped; do
	file="$LOGS/check-$logger/inkwell.log"
	lines=$(wc -l < "$file" | tr -d ' ')
	formed=$(grep -cE '^[0-9]{4}-[0-9]{2}-[0-9]{2}[ T][0-9:.,]+ .*INFO.*bench\.Orders.* order [0-9]+ placed by alice$' "$file" || true)
	echo "$logger: $lines lines, $formed well formed, $(($(wc -c < "$file") / lines)) bytes each"
	echo "first: $(head -1 "$file")"
done
for logger in chronicle chronicle-appender-per-thread; do
	echo "$logger: $(java $FLAGS -cp "$CP" versus.CountChronicleRecords "$LOGS/check-$logger/queue" 2>/dev/null | grep -E 'records|first' | paste -sd '|' - | sed 's/|first: /\nfirst: /')"
done
echo

for threads in $THREADS; do
	echo "JMH with $threads thread(s)..." >&2
	java -cp "$CP" org.openjdk.jmh.Main 'versus.InkwellVersusChronicle' -t "$threads" -p logger="$LOGGERS" \
		-jvmArgsAppend "$FLAGS -Dversus.dir=$LOGS" -rf csv -rff "$RESULTS/jmh-$threads.csv" >"$RESULTS/jmh-$threads.txt" 2>&1 \
		|| { cat "$RESULTS/jmh-$threads.txt" >&2; exit 1; }
done

echo "Log calls per second, millions. JMH, 2 forks x 5 iterations of 1 s, mean +/- 99.9% error."
echo
printf '%-30s' logger
for threads in $THREADS; do printf '%20s' "$threads thread(s)"; done
echo
for logger in $(echo "$LOGGERS" | tr ',' ' '); do
	printf '%-30s' "$logger"
	for threads in $THREADS; do
		awk -F, -v l="$logger" '{ gsub(/[\r"]/, "") } $1 ~ /\.info$/ && $NF == l { printf "%20s", sprintf("%.2f +/- %.2f", $5 / 1e6, $6 / 1e6) }' "$RESULTS/jmh-$threads.csv"
	done
	echo
done
