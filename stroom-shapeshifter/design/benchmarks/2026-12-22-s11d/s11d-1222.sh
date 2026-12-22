#!/bin/bash
# 2026-12-22, on the owner's word: design 55 S11(d)'s stages (2) and (3). HEAD (S11(c)) against
# the S11(d) snapshot in wt-s11d: PrintInlining on four hot rows, HEAD twice as the control; every
# run row, three alternated rounds of five forks; then ausearch at twenty forks a side over S11(b),
# S11(c) and S11(d), for S11(c)'s unexplained 2% (design 55 §6.16).
set -u
REPO=/mnt/shared/stroomworks/stroom-shapeshifter
OUT=/home/dev1/engine-bench/s11d-1222
JAVA=/home/dev1/.sdkman/candidates/java/25.0.3-tem/bin/java
INL='-XX:+UnlockDiagnosticVMOptions -XX:+PrintInlining'
PROJ=:stroom-shapeshifter:stroom-shapeshifter-engine
BASE=$(cd $REPO && git rev-parse --short HEAD)
OLD=7fb7533ff6
mkdir -p $OUT
log() { echo "$(date '+%F %T') $*"; }
quiet() { until [ "$(awk '{print ($1 < 0.7)}' /proc/loadavg)" = "1" ]; do sleep 20; done; }
cp_of() { (cd "$1" && ./gradlew --offline -q -I /home/dev1/bin/buildcp.gradle $PROJ:buildTestCp 2>/dev/null \
    | tr -d '\n' | sed 's/.*CPSTART//; s/CPEND.*//'); }
for c in $BASE $OLD; do
  [ -d /home/dev1/engine-bench/wt-$c ] || (cd $REPO && git worktree add --detach /home/dev1/engine-bench/wt-$c $c >/dev/null 2>&1)
done
declare -A CP
CP[base]=$(cp_of /home/dev1/engine-bench/wt-$BASE); CP[s11d]=$(cp_of /home/dev1/engine-bench/wt-s11d)
CP[s11b]=$(cp_of /home/dev1/engine-bench/wt-$OLD)
for k in base s11d s11b; do [ -z "${CP[$k]}" ] && { log "!!! no classpath $k"; exit 1; }; done
for t in /home/dev1/engine-bench/wt-$BASE /home/dev1/engine-bench/wt-s11d /home/dev1/engine-bench/wt-$OLD; do
  (cd $t && ./gradlew --stop -q)
done
log "built, base $BASE"
for w in regex_lines ausearch_dispatch win_sec avro_users; do
  for run in base s11d base-ctl; do
    k=${run%-ctl}; quiet; log "=== inl $w $run"
    taskset -c 4-15 $JAVA -cp "${CP[$k]}" org.openjdk.jmh.Main 'stroom.shapeshifter.engine.bench.EngineBenchmark.run$' \
      -p workload=$w -f 1 -wi 3 -i 2 -jvmArgsAppend "$INL" > $OUT/inl-$w-$run.log 2>&1 || log "!!! failed"
  done
done
for r in 1 2 3; do
  if [ $((r % 2)) = 1 ]; then pair="base s11d"; else pair="s11d base"; fi
  for k in $pair; do
    quiet; log "=== run-r$r-$k"
    taskset -c 4-15 $JAVA -cp "${CP[$k]}" org.openjdk.jmh.Main 'stroom.shapeshifter.engine.bench.EngineBenchmark.run$' \
      -f 5 -wi 3 -w 1s -i 5 -r 1s -rf json -rff $OUT/run-r$r-$k.json > $OUT/run-r$r-$k.log 2>&1 \
      && log "  ok" || log "  !!! FAILED"
  done
done
for r in 1 2; do
  if [ $r = 1 ]; then order="s11b base s11d"; else order="s11d base s11b"; fi
  for k in $order; do
    quiet; log "=== aus-r$r-$k"
    taskset -c 4-15 $JAVA -cp "${CP[$k]}" org.openjdk.jmh.Main 'stroom.shapeshifter.engine.bench.EngineBenchmark.run$' \
      -p workload=ausearch -f 10 -wi 3 -w 1s -i 5 -r 1s -rf json -rff $OUT/aus-r$r-$k.json > $OUT/aus-r$r-$k.log 2>&1 \
      && log "  ok" || log "  !!! FAILED"
  done
done
(cd $REPO && for c in $BASE $OLD; do git worktree remove --force /home/dev1/engine-bench/wt-$c; done; git worktree prune)
log "S11D DONE"
