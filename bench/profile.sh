#!/bin/zsh
set -uo pipefail
root=${0:A:h:h}
backend=$1 variant=$2 sink=$3 threads=$4
shift 4
jfr=$root/bench/work/profile-$backend-$variant-$sink-$threads.jfr
BENCH_JVM_FLAGS="-XX:+UnlockDiagnosticVMOptions -XX:+DebugNonSafepoints -XX:StartFlightRecording=filename=$jfr,settings=profile,+jdk.ExecutionSample#period=1ms,+jdk.NativeMethodSample#period=5ms,+jdk.ThreadCPULoad#period=100ms,+jdk.CPULoad#period=100ms" \
  $root/bench/run-one.sh $backend $variant throughput $sink $threads "$@"
jfr print --events jdk.ExecutionSample --stack-depth 6 $jfr | python3 $root/bench/hot.py
jfr print --events jdk.NativeMethodSample --stack-depth 6 $jfr | python3 $root/bench/hot.py native
jfr print --events jdk.ThreadCPULoad,jdk.CPULoad $jfr | python3 $root/bench/cpu.py
