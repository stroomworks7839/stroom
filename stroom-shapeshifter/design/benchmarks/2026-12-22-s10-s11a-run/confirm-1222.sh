#!/bin/bash
# 2026-12-22, on the owner's word: S11(a)'s moved rows at 10 forks, S10 against S11(a), alternated,
# then PrintInlining on avro_users (both, and S10 twice as the control).
set -u
REPO=/mnt/shared/stroomworks/stroom-shapeshifter
OUT=/home/dev1/engine-bench/confirm-1222
JAVA=/home/dev1/.sdkman/candidates/java/25.0.3-tem/bin/java
INL='-XX:+UnlockDiagnosticVMOptions -XX:+PrintInlining'
SS=:stroom-shapeshifter:stroom-shapeshifter
S10=bfb86b334c; S11A=72367597a2
mkdir -p $OUT
declare -A CP
log() { echo "$(date '+%F %T') $*"; }
quiet() { until [ "$(awk '{print ($1 < 0.7)}' /proc/loadavg)" = "1" ]; do sleep 20; done; }
prep() {
    local sha=$1 tree=/home/dev1/engine-bench/wt-$1
    [ -d "$tree" ] || (cd "$REPO" && git worktree prune && git worktree add --detach "$tree" "$sha" >/dev/null 2>&1) \
        || { log "!!! $sha worktree failed"; exit 1; }
    local cp
    cp=$(cd "$tree" && ./gradlew --offline -q -I /home/dev1/bin/buildcp.gradle "$SS-engine:buildTestCp" \
        2>"$OUT/build-$sha.err" | tr -d '\n' | sed 's/.*CPSTART//; s/CPEND.*//')
    [ -z "$cp" ] && { log "!!! $sha build failed"; exit 1; }
    CP[$sha]=$cp; log "built $sha"
}
log "begins"
prep $S10; prep $S11A
for t in /home/dev1/engine-bench/wt-*; do (cd "$t" && ./gradlew --stop -q) 2>/dev/null; done
(cd "$REPO" && ./gradlew --stop -q)
W='-p workload=avro_users,json_in_log_line,xml_native,ausearch'
for r in 1 2; do
    if [ $r = 1 ]; then pair="$S10 $S11A"; else pair="$S11A $S10"; fi
    for s in $pair; do
        quiet; log "=== ten-r$r-$s"
        taskset -c 4-15 "$JAVA" -cp "${CP[$s]}" org.openjdk.jmh.Main 'stroom.shapeshifter.engine.bench.EngineBenchmark.run$' \
            $W -f 5 -wi 3 -w 1s -i 5 -r 1s -rf json -rff "$OUT/ten-r$r-$s.json" > "$OUT/ten-r$r-$s.log" 2>&1 \
            && log "  ok" || log "  !!! FAILED"
    done
done
for run in $S10 $S11A $S10-ctl; do
    s=${run%-ctl}; quiet; log "=== inl-avro_users-$run"
    taskset -c 4-15 "$JAVA" -cp "${CP[$s]}" org.openjdk.jmh.Main 'stroom.shapeshifter.engine.bench.EngineBenchmark.run$' \
        -p workload=avro_users -f 1 -wi 3 -i 2 -jvmArgsAppend "$INL" > "$OUT/inl-avro_users-$run.log" 2>&1 \
        && log "  ok" || log "  !!! FAILED"
done
for s in $S10 $S11A; do (cd "$REPO" && git worktree remove --force /home/dev1/engine-bench/wt-$s) 2>/dev/null; done
(cd "$REPO" && git worktree prune)
log "CONFIRM DONE"
