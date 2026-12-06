#!/bin/zsh
set -uo pipefail
root=${0:A:h:h}
rounds=$1 mode=$2 out=$3
threads_list=(${=4})
sinks=(${=5})
competitors=(${=6})
shift 6
mkdir -p ${out:h}
for round in $(seq 1 $rounds); do
  for sink in $sinks; do
    for threads in $threads_list; do
      n=${#competitors}
      for i in $(seq 0 $((n - 1))); do
        c=${competitors[$(( (i + round - 1) % n + 1 ))]}
        backend=${c%%:*} variant=${c#*:}
        line=$($root/bench/run-one.sh $backend $variant $mode $sink $threads "$@")
        echo "round=$round $line" >> $out
        echo "round=$round $line" | tr ' ' '\n' | grep -E '^(round|setup|variant|sink|threads|gate|lines_per_s|p99_ns|load1)=' | tr '\n' ' '; echo
      done
    done
  done
done
