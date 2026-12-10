#!/bin/sh
set -eu
root=$(cd "$(dirname "$0")/.." && pwd)
cd "$root"
mvn -q ${MAVEN_FLAGS:-} -pl inkwell test-compile dependency:build-classpath -Dmdep.includeScope=test -Dmdep.outputFile=target/jmh-classpath.txt
exec java -cp "inkwell/target/test-classes:inkwell/target/classes:$(cat inkwell/target/jmh-classpath.txt)" inkwell.LoggingBenchmark "$@"
