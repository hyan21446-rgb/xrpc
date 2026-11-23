#!/bin/bash
# Spring Boot demo: provider (port 20881) + consumer direct-URL loop.
# Usage: ./scripts/demo-springboot.sh
set -u
cd "$(dirname "$0")/.."

LOG_DIR=target/demo-boot
mkdir -p "$LOG_DIR"
PROVIDER_PID=""

cleanup() {
  [ -n "$PROVIDER_PID" ] && kill "$PROVIDER_PID" 2>/dev/null
}
trap cleanup EXIT

echo "== starting provider (xrpc.port=20881) =="
mvn -q -pl xrpc-test exec:java \
  -Dexec.mainClass=com.xrpc.test.demo.boot.ProviderApp \
  -Dexec.args="--spring.profiles.active=provider" \
  > "$LOG_DIR/provider.log" 2>&1 &
PROVIDER_PID=$!

# wait for the RPC port
for i in $(seq 1 60); do
  if nc -z 127.0.0.1 20881 2>/dev/null; then break; fi
  if ! kill -0 "$PROVIDER_PID" 2>/dev/null; then
    echo "provider died during startup:"; tail -20 "$LOG_DIR/provider.log"; exit 1
  fi
  sleep 0.5
done
echo "== provider up (log: $LOG_DIR/provider.log) =="
sleep 1

echo "== running consumer (10 calls + 1 business exception) =="
mvn -q -pl xrpc-test exec:java \
  -Dexec.mainClass=com.xrpc.test.demo.boot.ConsumerApp \
  -Dexec.args="--spring.profiles.active=consumer" 2>&1 | tee "$LOG_DIR/consumer.log"

echo
echo "== consumer view =="
grep "call #" "$LOG_DIR/consumer.log" 2>/dev/null | head -3
echo "== provider view (same traceId on both sides) =="
grep "provider handling" "$LOG_DIR/provider.log" | head -3
echo "== done =="
