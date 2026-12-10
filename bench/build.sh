#!/bin/zsh
set -euo pipefail
root=${0:A:h:h}
lib=$root/bench/lib
out=${BUILD_OUT:-$root/bench/out/main}
rm -rf $out
mkdir -p $out/core $out/bench $out/logback $out/log4j2 $out/inkwell
log4j=$lib/log4j-api-2.24.3.jar:$lib/log4j-core-2.24.3.jar
javac --release 25 -d $out/core -cp $lib/slf4j-api-2.0.20.jar $(find ${CORE_SRC:-$root/inkwell/src/main/java} -name "*.java")
cp -R $root/inkwell/src/main/resources/. $out/core/
javac --release 25 -d $out/bench -cp $lib/slf4j-api-2.0.20.jar $(find $root/bench/src -name '*.java')
javac --release 25 -d $out/logback -cp $out/bench:$lib/slf4j-api-2.0.20.jar:$lib/logback-classic-1.6.5.jar:$lib/logback-core-1.6.5.jar $(find $root/bench/setup-logback -name '*.java')
javac --release 25 -d $out/log4j2 -cp $out/bench:$lib/slf4j-api-2.0.20.jar:$log4j $(find $root/bench/setup-log4j2 -name '*.java')
javac --release 25 -d $out/inkwell -cp $out/bench:$out/core:$lib/slf4j-api-2.0.20.jar $(find $root/bench/setup-inkwell -name '*.java')
echo built $out
