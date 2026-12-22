#!/bin/bash
# 2026-12-22, on the owner's word: design 55 S11(b)'s stages (2) and (3). HEAD (S11(a)'s code)
# against the working tree: PrintInlining on the lax rows and avro_users, HEAD twice as the control;
# then those rows timed at ten forks, two alternated rounds of five.
set -u
REPO=/mnt/shared/stroomworks/stroom-shapeshifter
OUT=/home/dev1/engine-bench/s11b-1222
JAVA=/home/dev1/.sdkman/candidates/java/25.0.3-tem/bin/java
INL='-XX:+UnlockDiagnosticVMOptions -XX:+PrintInlining'
PROJ=:stroom-shapeshifter:stroom-shapeshifter-engine
BASE=$(cd $REPO && git rev-parse --short HEAD)
ROWS=win_sec,win_sec_xml,win_sec_strict,apache_httpd,avro_users
mkdir -p $OUT
log() { echo "$(date '+%F %T') $*"; }
quiet() { until [ "$(awk '{print ($1 < 0.7)}' /proc/loadavg)" = "1" ]; do sleep 20; done; }
cp_of() { (cd "$1" && ./gradlew --offline -q -I /home/dev1/bin/buildcp.gradle $PROJ:buildTestCp 2>/dev/null \
    | tr -d '\n' | sed 's/.*CPSTART//; s/CPEND.*//'); }
WT=/home/dev1/engine-bench/wt-$BASE
[ -d $WT ] || (cd $REPO && git worktree add --detach $WT $BASE >/dev/null 2>&1)
declare -A CP
CP[base]=$(cp_of $WT); CP[s11b]=$(cp_of $REPO)
for k in base s11b; do [ -z "${CP[$k]}" ] && { log "!!! no classpath $k"; exit 1; }; done
(cd $REPO && ./gradlew --stop -q); (cd $WT && ./gradlew --stop -q)
log "built, base $BASE"
for w in ${ROWS//,/ }; do
  for run in base s11b base-ctl; do
    k=${run%-ctl}; quiet; log "=== inl $w $run"
    taskset -c 4-15 $JAVA -cp "${CP[$k]}" org.openjdk.jmh.Main 'stroom.shapeshifter.engine.bench.EngineBenchmark.run$' \
      -p workload=$w -f 1 -wi 3 -i 2 -jvmArgsAppend "$INL" > $OUT/inl-$w-$run.log 2>&1 || log "!!! failed"
  done
done
for r in 1 2; do
  if [ $r = 1 ]; then pair="base s11b"; else pair="s11b base"; fi
  for k in $pair; do
    quiet; log "=== ten-r$r-$k"
    taskset -c 4-15 $JAVA -cp "${CP[$k]}" org.openjdk.jmh.Main 'stroom.shapeshifter.engine.bench.EngineBenchmark.run$' \
      -p workload=$ROWS -f 5 -wi 3 -w 1s -i 5 -r 1s -rf json -rff $OUT/ten-r$r-$k.json > $OUT/ten-r$r-$k.log 2>&1 \
      && log "  ok" || log "  !!! FAILED"
  done
done
(cd $REPO && git worktree remove --force $WT && git worktree prune)
log "S11B DONE"
