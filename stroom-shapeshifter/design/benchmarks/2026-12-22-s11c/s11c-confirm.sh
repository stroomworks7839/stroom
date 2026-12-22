#!/bin/bash
# 2026-12-22: S11(c)'s ausearch -2.2%, confirmed at twenty forks a side, alternated in tens.
set -u
REPO=/mnt/shared/stroomworks/stroom-shapeshifter
OUT=/home/dev1/engine-bench/s11c-1222
JAVA=/home/dev1/.sdkman/candidates/java/25.0.3-tem/bin/java
PROJ=:stroom-shapeshifter:stroom-shapeshifter-engine
BASE=$(cd $REPO && git rev-parse --short HEAD)
quiet() { until [ "$(awk '{print ($1 < 0.7)}' /proc/loadavg)" = "1" ]; do sleep 20; done; }
cp_of() { (cd "$1" && ./gradlew --offline -q -I /home/dev1/bin/buildcp.gradle $PROJ:buildTestCp 2>/dev/null \
    | tr -d '\n' | sed 's/.*CPSTART//; s/CPEND.*//'); }
WT=/home/dev1/engine-bench/wt-$BASE
[ -d $WT ] || (cd $REPO && git worktree add --detach $WT $BASE >/dev/null 2>&1)
declare -A CP
CP[base]=$(cp_of $WT); CP[s11c]=$(cp_of /home/dev1/engine-bench/wt-s11c)
for t in $WT /home/dev1/engine-bench/wt-s11c; do (cd $t && ./gradlew --stop -q); done
for r in 1 2; do
  if [ $r = 1 ]; then pair="base s11c"; else pair="s11c base"; fi
  for k in $pair; do
    quiet; echo "$(date '+%T') === bis-r$r-$k"
    taskset -c 4-15 $JAVA -cp "${CP[$k]}" org.openjdk.jmh.Main 'stroom.shapeshifter.engine.bench.EngineBenchmark.run$' \
      -p workload=ausearch -f 10 -wi 3 -w 1s -i 5 -r 1s -rf json -rff $OUT/bis-r$r-$k.json > $OUT/bis-r$r-$k.log 2>&1
  done
done
(cd $REPO && git worktree remove --force $WT && git worktree prune)
echo "CONFIRM DONE"
