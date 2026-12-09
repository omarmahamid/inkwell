#!/bin/zsh
set -euo pipefail
here=${0:A:h}
repo=${M2_REPO:-$HOME/.m2/repository}
cp=$repo/org/openjdk/jmh/jmh-core/1.37/jmh-core-1.37.jar:$repo/net/sf/jopt-simple/jopt-simple/5.0.4/jopt-simple-5.0.4.jar:$repo/org/apache/commons/commons-math3/3.6.1/commons-math3-3.6.1.jar
processor=$repo/org/openjdk/jmh/jmh-generator-annprocess/1.37/jmh-generator-annprocess-1.37.jar
out=$here/out
rm -rf $out
mkdir -p $out
javac --add-modules jdk.incubator.vector -cp $cp -processorpath $processor:$cp -d $out $here/EscapeScan.java
java --add-modules jdk.incubator.vector -cp $out:$cp org.openjdk.jmh.Main EscapeScan "$@"
