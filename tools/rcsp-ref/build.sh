#!/bin/sh
# Build and run the RCSP reference self test. No external dependencies.
set -eu
cd "$(dirname "$0")"

JAVAC="${JAVAC:-javac}"
JAVA="${JAVA:-java}"

rm -rf out
mkdir -p out
find src -name '*.java' | sort > out/sources.txt

"$JAVAC" -encoding UTF-8 -source 8 -target 8 -Xlint:-options -d out @out/sources.txt
"$JAVA" -cp out xearbudsd.rcsp.SelfTest
