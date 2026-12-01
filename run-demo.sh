#!/usr/bin/env bash
# Runs all scenarios end-to-end and prints the reliability report.
#   ./run-demo.sh                 # syntax-level validation (JDK only, ~10 s)
#   BUILD=maven ./run-demo.sh     # also compiles the target app and runs its test suite in every sandbox
set -euo pipefail
cd "$(dirname "$0")"

JAR=sdlc-core/target/sdlc-core.jar
if [ ! -f "$JAR" ]; then
  if command -v mvn >/dev/null 2>&1 && mvn -q -B -DskipTests -pl sdlc-core -am package >/dev/null 2>&1; then
    echo "Built sdlc-core with Maven"
  else
    echo "Maven unavailable or offline: building sdlc-core with javac (it has no dependencies)"
    rm -rf sdlc-core/target/classes && mkdir -p sdlc-core/target/classes
    javac --release 17 -d sdlc-core/target/classes $(find sdlc-core/src/main/java -name '*.java')
    jar --create --file "$JAR" --main-class com.example.sdlc.cli.Main -C sdlc-core/target/classes .
  fi
fi

BUILD="${BUILD:-parse}"
for s in greenfield brownfield ambiguous drill-rollback drill-safestop; do
  echo
  echo ">>> scenario: $s"
  java -jar "$JAR" run --scenario "scenarios/$s.json" --build "$BUILD" --quiet || true
done

echo
java -jar "$JAR" report
