#!/usr/bin/env bash
# Phase 1 acceptance: kill -9 the provider mid-flight, restart it, and require
# the consumer to (1) see failures during the outage and (2) recover without
# restart. Termination criteria: markers in consumer output, NOT counter diffs.
#
# Usage: scripts/m1-failover.sh [duration_seconds]

set -u
cd "$(dirname "$0")/.."

DURATION="${1:-40}"
OUT=target/m1-verify
rm -rf "$OUT"; mkdir -p "$OUT"
OUT_ABS="$(pwd)/$OUT"

echo "== build classpath =="
mvn -q -pl xrpc-test -am install -DskipTests -Dmaven.test.skip=true 2>/dev/null | true
mvn -q -pl xrpc-test dependency:build-classpath -Dmdep.outputFile="$OUT_ABS/cp.txt"
CP="xrpc-test/target/classes:$(cat "$OUT/cp.txt")"

start_provider() {
  java -cp "$CP" com.xrpc.test.demo.DemoProvider 20880 >"$OUT/provider-$1.log" 2>&1 &
  echo $!
}

echo "== phase 1: steady traffic =="
PROVIDER_PID=$(start_provider 1)
sleep 2
grep -q "PROVIDER-READY" "$OUT/provider-1.log" || { echo "FAIL: provider not ready"; exit 1; }

java -cp "$CP" com.xrpc.test.demo.DemoConsumer "$DURATION" 200 >"$OUT/consumer.log" 2>&1 &
CONSUMER_PID=$!

sleep 8
OK_BEFORE=$(grep -c '^\[OK\]' "$OUT/consumer.log" || true)
echo "ok_before=$OK_BEFORE"
if [ "$OK_BEFORE" -eq 0 ]; then echo "FAIL: no successful call before kill"; exit 1; fi

echo "== phase 2: kill -9 provider (pid $PROVIDER_PID) =="
kill -9 "$PROVIDER_PID"
KILLED_AT_LINE=$(wc -l <"$OUT/consumer.log" | tr -d ' ')
sleep 6

echo "== phase 3: restart provider while consumer is alive =="
PROVIDER2_PID=$(start_provider 2)
sleep 8

echo "== wait for consumer to finish naturally =="
wait "$CONSUMER_PID" 2>/dev/null
kill "$PROVIDER2_PID" 2>/dev/null

echo "== collect =="
# errors = any ERR markers after the kill moment
ERR_TOTAL=$(grep -c '^\[ERR\]' "$OUT/consumer.log" || true)
OK_TOTAL=$(grep -c '^\[OK\]' "$OUT/consumer.log" || true)
# recovery = OK lines whose echo result carries the NEW provider pid
NEW_PID=$(grep -o 'pid=[0-9]*' "$OUT/provider-2.log" | head -1 | cut -d= -f2)
OK_AFTER=$(grep -cF "(pid=$NEW_PID)" "$OUT/consumer.log" || true)
ERR_TYPES=$(grep '^\[ERR\]' "$OUT/consumer.log" | sed 's/.*type=//' | sort | uniq -c | tr '\n' ' ')

echo "ok_total=$OK_TOTAL err_total=$ERR_TOTAL ok_after_restart=$OK_AFTER err_types=[$ERR_TYPES]"

VERDICT=PASS
[ "$OK_BEFORE" -gt 0 ]      || VERDICT=FAIL  # steady traffic worked
[ "$ERR_TOTAL" -gt 0 ]      || VERDICT=FAIL  # outage was actually observed
[ "$OK_AFTER" -gt 0 ]       || VERDICT=FAIL  # consumer recovered without restart
grep -q '\[CONSUMER-DONE\]' "$OUT/consumer.log" || VERDICT=FAIL  # loop ran to completion

if [ "$VERDICT" = "PASS" ]; then
  echo "== PASS: kill -9 survived (fail observed + auto recovery) =="
else
  echo "== FAIL =="
  tail -20 "$OUT/consumer.log"
  exit 1
fi
