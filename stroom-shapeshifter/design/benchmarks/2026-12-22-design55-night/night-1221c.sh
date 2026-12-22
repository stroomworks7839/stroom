#!/bin/bash
# The night of 2026-12-21, second part: the head-to-head again (the first ran from the wrong
# directory and found no fixtures), S8's JSON row confirmed, and the inlining probe's own noise.
set -u
REPO=/mnt/shared/stroomworks/stroom-shapeshifter
OUT=/home/dev1/engine-bench/night-1221
JAVA=/home/dev1/.sdkman/candidates/java/25.0.3-tem/bin/java
INL='-XX:+UnlockDiagnosticVMOptions -XX:+PrintInlining'
SS=:stroom-shapeshifter:stroom-shapeshifter
BASE=b6952b20b3; HEAD=0b4c39d230; PRE9=72e6e08d34; S9=808d47e4c7; S7=400f3d9db6; S8=1916949364
declare -A CP DIR
log() { echo "$(date '+%F %T') $*"; }
quiet() { until [ "$(awk '{print ($1 < 0.7)}' /proc/loadavg)" = "1" ]; do sleep 20; done; }
prep() {
    local sha=$1 key=$2 mod=$3 tree=/home/dev1/engine-bench/wt-$1
    if [ ! -d "$tree" ]; then
        (cd "$REPO" && git worktree prune && git worktree add --detach "$tree" "$sha" >/dev/null 2>&1) \
            || { log "!!! $sha worktree failed"; return 1; }
    fi
    local cp
    cp=$(cd "$tree" && ./gradlew --offline -q -I /home/dev1/bin/buildcp.gradle "$SS-$mod:buildTestCp" \
        2>"$OUT/build-$sha-$key.err" | tr -d '\n' | sed 's/.*CPSTART//; s/CPEND.*//')
    [ -z "$cp" ] && { log "!!! $sha $key build failed"; return 1; }
    CP[$sha-$key]=$cp; DIR[$sha-$key]=$tree/stroom-shapeshifter/stroom-shapeshifter-$mod
    log "built $sha $key"
}
# Run from the module's own directory, as Gradle's test task does: fixtures are found relative to it
jmh() {
    local stem=$1 key=$2; shift 2
    [ -z "${CP[$key]:-}" ] && { log "!!! skip $stem: no classpath $key"; return; }
    quiet; log "=== $stem"
    (cd "${DIR[$key]}" && taskset -c 4-15 "$JAVA" -cp "${CP[$key]}" org.openjdk.jmh.Main "$@" \
        -rf json -rff "$OUT/$stem.json" > "$OUT/$stem.log" 2>&1) && log "  ok" || log "  !!! FAILED $stem"
    grep -q -m1 -E '<failure>' "$OUT/$stem.log" && log "  !!! errors in $stem.log"
}
# rotate <tag> <rounds> <key...>: every key once a round, the order rotated round by round
rotate() {
    local tag=$1 rounds=$2; shift 2; local keys=("$@") n=$#
    for r in $(seq 1 "$rounds"); do for i in $(seq 0 $((n - 1))); do
        local k=${keys[$(( (i + r - 1) % n ))]}
        jmh "$tag-r$r-${k%%-*}" "$k" "${ARGS[@]}"
    done; done
}
log "part three begins"
prep $PRE9 regex regex; prep $S9 regex regex
prep $S7 xmlbench xmlbench; prep $S8 xmlbench xmlbench
for t in "$REPO" /home/dev1/engine-bench/wt-*; do (cd "$t" && ./gradlew --stop -q) 2>/dev/null; done
log "builds done"
ARGS=('.*EndAnchoredSearchBenchmark.simulate$' -p shape=FILENAME_HIT,KV_MISS,BOUNDED_MISS -f 10)
rotate pike10 2 $PRE9-regex $S9-regex
ARGS=('stroom.shapeshifter.xmlbench.XmlParseBenchmark.(shapeshifterBytes|shapeshifterNativeBytes|woodstoxStaxBytes)' -p records=1000000 -f 5)
rotate xml5 2 $S7-xmlbench $S8-xmlbench
for s in $PRE9 $S9 $S7 $S8; do
    (cd "$REPO" && git worktree remove --force /home/dev1/engine-bench/wt-$s) 2>/dev/null
done
(cd "$REPO" && git worktree prune)
log "PART THREE DONE"
