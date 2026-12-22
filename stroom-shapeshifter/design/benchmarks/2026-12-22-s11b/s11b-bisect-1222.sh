#!/bin/bash
# 2026-12-22, on the owner's word: bisect S11(b)'s win_sec_strict cost. HEAD (S11(a)), S11(b) as
# built, and the variant that moves the lax methods unchanged (no LaxPass absorption), rotated over
# four rounds of five forks on the two slowed rows.
set -u
REPO=/mnt/shared/stroomworks/stroom-shapeshifter
OUT=/home/dev1/engine-bench/s11b-bisect
JAVA=/home/dev1/.sdkman/candidates/java/25.0.3-tem/bin/java
PROJ=:stroom-shapeshifter:stroom-shapeshifter-engine
BASE=$(cd $REPO && git rev-parse --short HEAD)
mkdir -p $OUT
log() { echo "$(date '+%F %T') $*"; }
quiet() { until [ "$(awk '{print ($1 < 0.7)}' /proc/loadavg)" = "1" ]; do sleep 20; done; }
cp_of() { (cd "$1" && ./gradlew --offline -q -I /home/dev1/bin/buildcp.gradle $PROJ:buildTestCp 2>/dev/null \
    | tr -d '\n' | sed 's/.*CPSTART//; s/CPEND.*//'); }
WT=/home/dev1/engine-bench/wt-$BASE
[ -d $WT ] || (cd $REPO && git worktree add --detach $WT $BASE >/dev/null 2>&1)
declare -A CP
CP[base]=$(cp_of $WT); CP[s11b]=$(cp_of /home/dev1/engine-bench/wt-s11b); CP[move]=$(cp_of /home/dev1/engine-bench/wt-s11bv)
for k in base s11b move; do [ -z "${CP[$k]}" ] && { log "!!! no classpath $k"; exit 1; }; done
for t in $WT /home/dev1/engine-bench/wt-s11b /home/dev1/engine-bench/wt-s11bv; do (cd $t && ./gradlew --stop -q); done
log "built"
ORDER=("base s11b move" "s11b move base" "move base s11b" "base move s11b")
for r in 1 2 3 4; do for k in ${ORDER[$((r-1))]}; do
    quiet; log "=== r$r-$k"
    taskset -c 4-15 $JAVA -cp "${CP[$k]}" org.openjdk.jmh.Main 'stroom.shapeshifter.engine.bench.EngineBenchmark.run$' \
      -p workload=win_sec_strict,win_sec_xml -f 5 -wi 3 -w 1s -i 5 -r 1s -rf json -rff $OUT/bis-r$r-$k.json \
      > $OUT/bis-r$r-$k.log 2>&1 && log "  ok" || log "  !!! FAILED"
done; done
(cd $REPO && git worktree remove --force $WT && git worktree prune)
log "BISECT DONE"
