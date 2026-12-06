#!/bin/zsh
set -euo pipefail
root=${0:A:h:h}
work=$root/bench/work/text
mkdir -p $work
ink=${INKWELL_BACKEND:-inkwell}
for backend variant in logback sync logback async-blocking logback async-lossy log4j2 async log4j2 sync $ink heap $ink mapped; do
  BENCH_WORK=$work/$backend-$variant $root/bench/run-one.sh $backend $variant throughput file 4 -Dbench.warm=400 -Dbench.lines=400 | grep -o 'gate=[A-Z]*'
  sed -E 's/^[0-9]{4}-[0-9]{2}-[0-9]{2} [0-9]{2}:[0-9]{2}:[0-9]{2},[0-9]{3} /<TS> /' $work/$backend-$variant/out-${backend%%-*}.log | sort > $work/$backend-$variant.masked
done
reference=$work/logback-sync.masked
failed=0
for f in $work/*.masked; do
  if cmp -s $reference $f; then
    echo "same text as logback sync: ${f:t} ($(wc -l < $f | tr -d ' ') lines)"
  elif [[ $f == *lossy* && -z $(comm -13 $reference $f) ]]; then
    echo "subset of logback sync text, lossy drops: ${f:t} ($(wc -l < $f | tr -d ' ') lines)"
  else
    echo "TEXT DIFFERS: ${f:t}"
    failed=1
  fi
done
echo lines not matching the exact expected shape in inkwell mapped output: $(grep -cvE '^[0-9]{4}-[0-9]{2}-[0-9]{2} [0-9]{2}:[0-9]{2}:[0-9]{2},[0-9]{3} \[w[0-9]{2}\] INFO  bench\.Orders user=u[0-9]{2}, req=r-[0-9]{2} - order [0-9]+ placed by w[0-9]{2}$' $work/$ink-mapped/out-inkwell.log || true)
exit $failed
