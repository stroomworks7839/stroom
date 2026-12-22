#!/bin/bash
# S11(a)'s stage (2): PrintInlining on the hot rows, HEAD against the working tree, and HEAD twice as
# the control for a single fork's noise.
set -u
REPO=/mnt/shared/stroomworks/stroom-shapeshifter
OUT=/home/dev1/engine-bench/s11a
JAVA=/home/dev1/.sdkman/candidates/java/25.0.3-tem/bin/java
INL='-XX:+UnlockDiagnosticVMOptions -XX:+PrintInlining'
PROJ=:stroom-shapeshifter:stroom-shapeshifter-engine
BASE=$(cd $REPO && git rev-parse --short HEAD)
mkdir -p $OUT
quiet() { until [ "$(awk '{print ($1 < 0.7)}' /proc/loadavg)" = "1" ]; do sleep 20; done; }
cp_of() { (cd "$1" && ./gradlew --offline -q -I /home/dev1/bin/buildcp.gradle $PROJ:buildTestCp 2>/dev/null \
    | tr -d '\n' | sed 's/.*CPSTART//; s/CPEND.*//'); }
WT=/home/dev1/engine-bench/wt-$BASE
[ -d $WT ] || (cd $REPO && git worktree add --detach $WT $BASE >/dev/null 2>&1)
declare -A CP
CP[base]=$(cp_of $WT); CP[s11a]=$(cp_of $REPO)
for k in base s11a; do [ -z "${CP[$k]}" ] && { echo "!!! no classpath $k"; exit 1; }; done
(cd $REPO && ./gradlew --stop -q); (cd $WT && ./gradlew --stop -q)
for w in regex_lines ausearch_dispatch win_sec; do
  for run in base s11a base-ctl; do
    k=${run%-ctl}; quiet; echo "=== $w $run $(date +%T)"
    taskset -c 4-15 $JAVA -cp "${CP[$k]}" org.openjdk.jmh.Main 'stroom.shapeshifter.engine.bench.EngineBenchmark.run$' \
      -p workload=$w -f 1 -wi 3 -i 2 -jvmArgsAppend "$INL" > $OUT/inl-$w-$run.log 2>&1 || echo "!!! failed"
  done
done
(cd $REPO && git worktree remove --force $WT && git worktree prune)
echo "S11A PROBE DONE"
