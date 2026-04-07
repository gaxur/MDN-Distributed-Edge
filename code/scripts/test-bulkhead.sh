#!/usr/bin/env bash
# ─────────────────────────────────────────────────────────────────────────────
# test-bulkhead.sh
# Isolates the Bulkhead pattern: max 5 concurrent calls
# Sends many concurrent requests to saturate the semaphore.
# ─────────────────────────────────────────────────────────────────────────────

ORDER_URL="http://localhost:8080"
PRODUCT_URL="http://localhost:8081"

echo "=== Bulkhead Pattern Test ==="
echo "Config: max-concurrent-calls=5, max-wait=100ms"
echo ""

echo "[1] Setting product-service to SLOW mode (5s response)"
echo "    This keeps threads occupied so we can saturate the bulkhead"
curl -sf -X POST "$PRODUCT_URL/admin/mode/slow"
echo ""

echo "[2] Sending 10 concurrent requests (only 5 can be served at once)"
echo ""

PIDS=()
for i in $(seq 1 10); do
    (
        printf "  Request %-2d → " "$i"
        RESULT=$(curl -sf "$ORDER_URL/orders/products" 2>&1)
        if echo "$RESULT" | grep -q "unavailable"; then
            echo "BULKHEAD or TIMEOUT fallback"
        else
            echo "OK (served)"
        fi
    ) &
    PIDS+=($!)
    sleep 0.05  # slight stagger so they're nearly simultaneous
done

# Wait for all background jobs
for PID in "${PIDS[@]}"; do
    wait "$PID"
done

echo ""
echo "Expected: first 5 served, remaining 5 get bulkhead fallback"
echo "Check logs for: '🚧 BULKHEAD full for product id=...'"

echo ""
echo "[3] Restoring product-service"
curl -sf -X POST "$PRODUCT_URL/admin/mode/normal"
echo ""
