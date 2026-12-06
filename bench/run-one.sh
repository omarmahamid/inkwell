#!/bin/zsh
set -uo pipefail
root=${0:A:h:h}
lib=$root/bench/lib
out=$root/bench/out/main
backend=$1 variant=$2 mode=$3 sink=$4 threads=$5
shift 5
work=${BENCH_WORK:-$root/bench/work}
mkdir -p $work
build_tag=${backend#inkwell}
build_tag=${build_tag#-}
if [[ $backend == inkwell* && -n $build_tag ]]; then out=$root/bench/out/$build_tag; backend=inkwell; fi
backend_flags=()
case $backend in
  log4j2) cp=$out/bench:$out/log4j2:$lib/slf4j-api-2.0.20.jar:$lib/log4j-api-2.24.3.jar:$lib/log4j-core-2.24.3.jar:$lib/log4j-slf4j2-impl-2.24.3.jar:$lib/disruptor-3.4.4.jar; setup=bench.Log4j2Setup
    if [[ $variant == async ]]; then backend_flags=(-DLog4jContextSelector=org.apache.logging.log4j.core.async.AsyncLoggerContextSelector -Dlog4j2.AsyncQueueFullPolicy=Default); fi ;;
  logback) cp=$out/bench:$out/logback:$lib/slf4j-api-2.0.20.jar:$lib/logback-classic-1.6.5.jar:$lib/logback-core-1.6.5.jar; setup=bench.LogbackSetup ;;
  inkwell) cp=$out/bench:$out/inkwell:$out/core:$lib/slf4j-api-2.0.20.jar; setup=bench.InkwellSetup ;;
  *) echo "unknown backend $backend" >&2; exit 2 ;;
esac
load=$(uptime | sed -E 's/.*load averages?: ([0-9.]+).*/\1/')
rm -f $work/ring-$backend.bin
result=$(java -Xms2g -Xmx2g -XX:+UseG1GC ${=BENCH_JVM_FLAGS:-} $backend_flags -cp $cp \
  -Dbench.setup=$setup -Dbench.variant=$variant -Dbench.mode=$mode -Dbench.sink=$sink -Dbench.threads=$threads \
  -Dbench.file=$work/out-$backend.log -Dbench.ringFile=$work/ring-$backend.bin "$@" bench.Main 2>$work/stderr-$backend.txt | grep -a '^RESULT')
code=$?
if [[ -z $result ]]; then
  result="RESULT setup=$backend variant=$variant mode=$mode sink=$sink threads=$threads gate=CRASH stderr=$(head -c 300 $work/stderr-$backend.txt | tr '\n\t ' ';;;')"
fi
echo "$result load1=$load build=${build_tag:-main}"
