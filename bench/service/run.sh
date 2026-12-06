#!/bin/sh
set -u
here=$(cd "$(dirname "$0")" && pwd)
rounds=${1:-3}
out=${2:-$here/../results/service.txt}
work=$here/../work/service
port=8793
warm=30000
timed=150000
clients=32
mkdir -p "$work"

run_one() {
    variant=$1
    lines=$2
    round=$3
    case $variant in
        inkwell) jar=$here/target/service-inkwell.jar; extra="" ;;
        logback-sync) jar=$here/target/service-logback.jar; extra="--logging.config=classpath:logback-sync.xml" ;;
        logback-async) jar=$here/target/service-logback.jar; extra="--logging.config=classpath:logback-async.xml" ;;
    esac
    log=$work/$variant.log
    rm -f "$log" "$work/inkwell-ring.bin"
    (cd "$work" && exec java -Xms1g -Xmx1g -jar "$jar" --server.port=$port $extra > "$log" 2>&1) &
    server=$!
    tries=0
    until curl -s -o /dev/null "http://127.0.0.1:$port/work/1?lines=0"; do
        tries=$((tries + 1))
        if [ $tries -gt 120 ]; then
            echo "variant=$variant lines=$lines round=$round gate=NOSTART" >> "$out"
            kill $server 2>/dev/null
            return
        fi
        perl -e 'select(undef,undef,undef,0.25)'
    done
    ab -q -k -c $clients -n $warm "http://127.0.0.1:$port/work/7?lines=$lines" > /dev/null 2>&1
    load=$(sysctl -n vm.loadavg | awk '{print $2}')
    report=$work/$variant.ab
    ab -q -k -c $clients -n $timed "http://127.0.0.1:$port/work/7?lines=$lines" > "$report" 2>&1
    kill -TERM $server
    wait $server 2>/dev/null
    rps=$(awk '/^Requests per second/{print $4}' "$report")
    failed=$(awk '/^Failed requests/{print $3}' "$report")
    p50=$(awk '$1=="50%"{print $2}' "$report")
    p99=$(awk '$1=="99%"{print $2}' "$report")
    longest=$(awk '$1=="100%"{print $2}' "$report")
    written=$(grep -c "order 7 step" "$log")
    expected=$(( (warm + timed) * lines ))
    gate=PASS
    if [ "$written" != "$expected" ] || [ "${failed:-1}" != "0" ]; then
        gate=FAIL
    fi
    echo "variant=$variant lines=$lines round=$round rps=$rps p50_ms=$p50 p99_ms=$p99 max_ms=$longest failed=$failed written=$written expected=$expected gate=$gate load1=$load" >> "$out"
}

round=1
while [ $round -le $rounds ]; do
    for lines in 0 10 50; do
        for variant in logback-sync logback-async inkwell; do
            run_one $variant $lines $round
        done
    done
    round=$((round + 1))
done
