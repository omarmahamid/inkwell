#!/bin/zsh
set -uo pipefail
root=${0:A:h:h}
out=${BUILD_OUT:-$root/bench/out/main}
iterations=${1:-20}
threads=${2:-8}
java -cp $out/bench bench.KillTest $iterations $threads $out/bench:$out/inkwell:$out/core:$root/bench/lib/slf4j-api-2.0.20.jar $root/bench/work/kill
