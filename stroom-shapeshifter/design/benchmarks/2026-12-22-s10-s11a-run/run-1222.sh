#!/bin/bash
# 2026-12-22, on the owner's word: stage (3) for design 55's S10 and S11(a), the engine's run rows,
# three commits rotated round by round: S10's parent, S10, S11(a).
set -u
REPO=/mnt/shared/stroomworks/stroom-shapeshifter
OUT=/home/dev1/engine-bench/run-1222
JAVA=/home/dev1/.sdkman/candidates/java/25.0.3-tem/bin/java
SS=:stroom-shapeshifter:stroom-shapeshifter
PRE=25e2f96b68; S10=bfb86b334c; S11A=72367597a2
mkdir -p $OUT
declare -A CP
log() { echo "$(date '+%F %T') $*"; }
quiet() { until [ "$(awk '{print ($1 < 0.7)}' /proc/loadavg)" = "1" ]; do sleep 20; done; }
prep() {
    local sha=$1 tree=/home/dev1/engine-bench/wt-$1
    if [ ! -d "$tree" ]; then
        (cd "$REPO" && git worktree prune && git worktree add --detach "$tree" "$sha" >/dev/null 2>&1) \
            || { log "!!! $sha worktree failed"; exit 1; }
    fi
    local cp
    cp=$(cd "$tree" && ./gradlew --offline -q -I /home/dev1/bin/buildcp.gradle "$SS-engine:buildTestCp" \
        2>"$OUT/build-$sha.err" | tr -d '\n' | sed 's/.*CPSTART//; s/CPEND.*//')
    [ -z "$cp" ] && { log "!!! $sha build failed"; exit 1; }
    CP[$sha]=$cp; log "built $sha"
}
jmh() {
    local stem=$1 sha=$2
    quiet; log "=== $stem"
    taskset -c 4-15 "$JAVA" -cp "${CP[$sha]}" org.openjdk.jmh.Main 'stroom.shapeshifter.engine.bench.EngineBenchmark.run$' \
        -f 5 -wi 3 -w 1s -i 5 -r 1s -rf json -rff "$OUT/$stem.json" > "$OUT/$stem.log" 2>&1 \
        && log "  ok" || log "  !!! FAILED $stem"
}
log "begins"
for s in $PRE $S10 $S11A; do prep $s; done
for t in /home/dev1/engine-bench/wt-*; do (cd "$t" && ./gradlew --stop -q) 2>/dev/null; done
(cd "$REPO" && ./gradlew --stop -q)
ORDER=("$PRE $S10 $S11A" "$S10 $S11A $PRE" "$S11A $PRE $S10")
for r in 1 2 3; do for s in ${ORDER[$((r-1))]}; do jmh "run-r$r-$s" $s; done; done
for s in $PRE $S10 $S11A; do (cd "$REPO" && git worktree remove --force /home/dev1/engine-bench/wt-$s) 2>/dev/null; done
(cd "$REPO" && git worktree prune)
log "RUN DONE"
