#!/usr/bin/env bash
set -euo pipefail

usage() {
  echo "Usage: $0 OUTPUT_DIRECTORY [100000-row XLSX]"
  echo "Optional environment: MVN, FESOD_BENCH_FORKS, FESOD_BENCH_MAX_FORKS,"
  echo "                      FESOD_BENCH_WARMUP, FESOD_BENCH_PAIRS"
}

if [[ ${1:-} == --help || ${1:-} == -h ]]; then usage; exit 0; fi
if [[ $# -lt 1 || $# -gt 2 ]]; then usage >&2; exit 2; fi
if [[ $(uname -s) != Darwin || $(uname -m) != arm64 ]]; then
  echo "This benchmark requires Apple Silicon macOS." >&2
  exit 2
fi
if [[ $(sysctl -n hw.nperflevels) != 2 || $(sysctl -n hw.perflevel0.name) != Performance \
      || $(sysctl -n hw.perflevel1.name) != Efficiency ]]; then
  echo "Expected performance level 0 = Performance and level 1 = Efficiency." >&2
  exit 2
fi

script_dir=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
repo=$(cd "$script_dir/../.." && pwd)
support="$script_dir/fesod-matched"
module="$repo/tiny-export/tiny-export-fesod-rc7"
mvn=${MVN:-mvn}
forks=${FESOD_BENCH_FORKS:-3}
warmup=${FESOD_BENCH_WARMUP:-6}
pairs=${FESOD_BENCH_PAIRS:-12}
max_forks=${FESOD_BENCH_MAX_FORKS:-9}
for n in "$forks" "$max_forks" "$warmup" "$pairs"; do
  if [[ ! $n =~ ^[1-9][0-9]*$ ]]; then
    echo "Fork count, warm-up pairs and measured pairs must be positive integers." >&2
    exit 2
  fi
done
if (( max_forks < forks )); then
  echo "FESOD_BENCH_MAX_FORKS must be at least FESOD_BENCH_FORKS." >&2
  exit 2
fi
for tool in "$mvn" clang python3; do
  command -v "$tool" >/dev/null || { echo "Required tool not found: $tool" >&2; exit 2; }
done
jdk=${JAVA_HOME:-$(/usr/libexec/java_home -v 25)}
java="$jdk/bin/java"
javac="$jdk/bin/javac"
if [[ ! -x $java || ! -x $javac || ! -f $jdk/include/jni.h ]]; then
  echo "Set JAVA_HOME to a local JDK (25 was used for the acceptance benchmark)." >&2
  exit 2
fi

fixture=""
if [[ $# == 2 ]]; then
  fixture=$(cd "$(dirname "$2")" && pwd)/$(basename "$2")
  [[ -f $fixture ]] || { echo "Fixture not found: $fixture" >&2; exit 2; }
fi
mkdir -p "$1"
output=$(cd "$1" && pwd)
if [[ -n $(ls -A "$output") ]]; then
  echo "Choose an empty output directory: $output" >&2
  exit 2
fi

work=$(mktemp -d "${TMPDIR:-/tmp}/fesod-matched.XXXXXXXX")
trap 'rm -rf "$work"' EXIT
mkdir -p "$work/classes" "$work/java-tmp"
work=$(cd "$work" && pwd -P)

echo "Building Fesod RC7 compatibility JAR and resolving POI dependencies"
dependency_plugin=org.apache.maven.plugins:maven-dependency-plugin:3.8.1
if ! (
  cd "$repo" || exit 1
  export JAVA_HOME="$jdk"
  "$mvn" -B -pl tiny-export/tiny-export-fesod-rc7 -am -DskipTests -Dpoi.version=6.0.0 package || exit 1
  "$mvn" -B -f "$module/pom.xml" -Dpoi.version=6.0.0 "$dependency_plugin:build-classpath" \
    -DincludeScope=runtime -Dmdep.outputFile="$work/runtime.cp" || exit 1
  for artifact in poi poi-ooxml poi-ooxml-lite; do
    "$mvn" -B -f "$module/pom.xml" "$dependency_plugin:copy" \
      -Dartifact="org.apache.poi:$artifact:5.5.1" -DoutputDirectory="$work" || exit 1
  done
) >"$output/maven.log" 2>&1; then
  tail -35 "$output/maven.log" >&2
  exit 1
fi

python3 "$support/analyze.py" prepare "$work" "$module/target/tiny-export-fesod-rc7-1.0.0.jar"
clang -arch arm64 -dynamiclib -O2 -I "$jdk/include" -I "$jdk/include/darwin" \
  "$support/thread-counts.c" -o "$work/thread-counts.dylib"
new_cp=$(cat "$work/new.cp")
"$javac" -cp "$new_cp" -d "$work/classes" "$support/"*.java

if [[ -z $fixture ]]; then
  fixture="$output/fixture.xlsx"
  if ! "$java" -Xmx1024m -Djava.io.tmpdir="$work/java-tmp" \
      -cp "$work/classes:$new_cp" FesodReadWorkload "$fixture" >"$output/fixture.log" 2>&1; then
    tail -25 "$output/fixture.log" >&2
    exit 1
  fi
fi
{
  "$java" -version
  sw_vers
  uname -m
  echo "fixture=$fixture"
} >"$output/environment.txt" 2>&1

for ((fork = 1; fork <= max_forks; fork++)); do
  echo "JVM $fork/$max_forks: $warmup warm-up pairs, $pairs measured pairs"
  if ! "$java" --enable-native-access=ALL-UNNAMED -Xms1024m -Xmx1024m \
      -Djava.io.tmpdir="$work/java-tmp" -cp "$work/classes" FesodMatchedBenchmark \
      "$work/thread-counts.dylib" "$work/classes" "$work/old.cp" "$work/new.cp" \
      "$fixture" "$fork" "$warmup" "$pairs" >"$output/fork-$fork.log" 2>&1; then
    tail -25 "$output/fork-$fork.log" >&2
    exit 1
  fi
  if (( fork < forks )); then
    continue
  fi
  if python3 "$support/analyze.py" analyze "$output" "$fixture" "$fork" "$warmup" "$pairs" \
      --initial-forks "$forks" --max-forks "$max_forks"; then
    exit 0
  else
    status=$?
    if (( status != 3 || fork == max_forks )); then
      exit "$status"
    fi
  fi
  echo "Collecting one more JVM batch."
done
