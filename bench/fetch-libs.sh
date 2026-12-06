#!/bin/zsh
set -euo pipefail
root=${0:A:h:h}
mvn -q -f $root/pom.xml -Pbench-libs dependency:copy-dependencies -DincludeScope=runtime -DoutputDirectory=$root/bench/lib
ls $root/bench/lib
