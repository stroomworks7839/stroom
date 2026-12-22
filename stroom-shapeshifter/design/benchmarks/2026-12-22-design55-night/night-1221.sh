#!/bin/bash
# The night of 2026-12-21: design 55's deferred measurements, asked for by the owner.
# Order is priority: what is unfinished by morning matters least.
set -u
REPO=/mnt/shared/stroomworks/stroom-shapeshifter
OUT=/home/dev1/engine-bench/night-1221
JAVA=/home/dev1/.sdkman/candidates/java/25.0.3-tem/bin/java
INL='-XX:+UnlockDiagnosticVMOptions -XX:+PrintInlining'
SS=:stroom-shapeshifter:stroom-shapeshifter
BASE=b6952b20b3; HEAD=0b4c39d230      # before design 55's S2, and T3
PRE9=72e6e08d34; S9=808d47e4c7        # S9 (and S6's cold half)
S7=400f3d9db6                         # S7; its parent is S9
S8=1916949364                         # S8; its parent is S7
declare -A CP
log() { echo "$(date '+%F %T') $*"; }
quiet() { until [ "$(awk '{print ($1 < 0.7)}' /proc/loadavg)" = "1" ]; do sleep 20; done; }

# prep <sha> <key> <project>: a detached worktree per sha, the project's test classpath built
prep() {
    local sha=$1 key=$2 proj=$3 tree=/home/dev1/engine-bench/wt-$1
    if [ ! -d "$tree" ]; then
        (cd "$REPO" && git worktree prune && git worktree add --detach "$tree" "$sha" >/dev/null 2>&1) \
            || { log "!!! $sha worktree failed"; return 1; }
    fi
    local cp
    cp=$(cd "$tree" && ./gradlew --offline -q -I /home/dev1/bin/buildcp.gradle "$proj:buildTestCp" \
        2>"$OUT/build-$sha-$key.err" | tr -d '\n' | sed 's/.*CPSTART//; s/CPEND.*//')
    if [ -z "$cp" ]; then log "!!! $sha $key build failed"; tail -5 "$OUT/build-$sha-$key.err"; return 1; fi
    CP[$sha-$key]=$cp
    log "built $sha $key"
}

# jmh <file-stem> <sha-key> <args...>
jmh() {
    local stem=$1 key=$2; shift 2
    [ -z "${CP[$key]:-}" ] && { log "!!! skip $stem: no classpath $key"; return; }
    quiet
    log "=== $stem"
    taskset -c 4-15 "$JAVA" -cp "${CP[$key]}" org.openjdk.jmh.Main "$@" -rf json -rff "$OUT/$stem.json" \
        > "$OUT/$stem.log" 2>&1 && log "  ok" || log "  !!! FAILED $stem"
}

# interleave <tag> <rounds> <keyA> <keyB> <args...>: A,B then B,A, round by round
interleave() {
    local tag=$1 rounds=$2 a=$3 b=$4; shift 4
    for r in $(seq 1 "$rounds"); do
        if [ $((r % 2)) = 1 ]; then pair="$a $b"; else pair="$b $a"; fi
        for k in $pair; do jmh "$tag-r$r-${k%%-*}" "$k" "$@"; done
    done
}

log "night begins"
prep $BASE engine $SS-engine; prep $HEAD engine $SS-engine
prep $PRE9 regex $SS-regex;   prep $S9 regex $SS-regex
prep $S9 pipeline $SS-pipeline; prep $S7 pipeline $SS-pipeline
prep $S7 xmlbench $SS-xmlbench; prep $S8 xmlbench $SS-xmlbench
prep $S7 parquet $SS-format-parquet; prep $S8 parquet $SS-format-parquet
(cd "$REPO" && ./gradlew --stop -q)
for t in /home/dev1/engine-bench/wt-*; do (cd "$t" && ./gradlew --stop -q) 2>/dev/null; done
log "builds done"

# 1. Inlining (stage 2): the engine's hot rows across design 55, the tree and Pike across S9
for s in $BASE $HEAD; do for w in regex_lines ausearch_dispatch win_sec; do
    jmh "inl-engine-$w-$s" $s-engine 'stroom.shapeshifter.engine.bench.EngineBenchmark.run$' \
        -p workload=$w -f 1 -wi 3 -i 2 -jvmArgsAppend "$INL"
done; done
for s in $PRE9 $S9; do for m in tree simulate; do for sh in BOUNDED_MISS KV_HIT; do
    jmh "inl-regex-$m-$sh-$s" $s-regex ".*EndAnchoredSearchBenchmark.$m\$" \
        -p shape=$sh -f 1 -wi 3 -i 2 -jvmArgsAppend "$INL"
done; done; done

# 2. The engine's run rows across design 55, every workload
interleave run 3 $BASE-engine $HEAD-engine 'stroom.shapeshifter.engine.bench.EngineBenchmark.run$' \
    -f 5 -wi 3 -w 1s -i 5 -r 1s

# 3. S7: the DS3 head-to-head
interleave h2h 3 $S9-pipeline $S7-pipeline 'stroom.shapeshifter.pipeline.bench.Ds3HeadToHeadBenchmark'

# 4. S8: the readers, at a million records
interleave json 3 $S7-xmlbench $S8-xmlbench \
    'stroom.shapeshifter.xmlbench.JsonParseBenchmark.(shapeshifter.*|jacksonBytes)' -p records=1000000
interleave xml 3 $S7-xmlbench $S8-xmlbench \
    'stroom.shapeshifter.xmlbench.XmlParseBenchmark.(shapeshifter.*|woodstoxStaxBytes)' -p records=1000000
interleave parquet 3 $S7-parquet $S8-parquet 'stroom.shapeshifter.format.parquet.ParquetReadBenchmark'

# 5. S9: the tree and Pike timed
interleave regex 3 $PRE9-regex $S9-regex '.*EndAnchoredSearchBenchmark.(tree|simulate)$'

# 6. The engine's compile rows across design 55
interleave compile 3 $BASE-engine $HEAD-engine 'stroom.shapeshifter.engine.bench.EngineBenchmark.compile$' \
    -f 5 -wi 3 -w 1s -i 5 -r 1s

for s in $BASE $HEAD $PRE9 $S9 $S7 $S8; do
    (cd "$REPO" && git worktree remove --force /home/dev1/engine-bench/wt-$s) 2>/dev/null
done
(cd "$REPO" && git worktree prune)
log "NIGHT DONE"
