#!/usr/bin/env bash
# ─────────────────────────────────────────────────────────────────────────────
# test-circuit-breaker.sh
# Isolates the Circuit Breaker pattern for observation.
# ─────────────────────────────────────────────────────────────────────────────

ORDER_URL="http://localhost:8080"
PRODUCT_URL="http://localhost:8081"

echo "=== Circuit Breaker Test ==="
echo "Config: opens after 50% failure in last 10 calls"
echo ""

# 1. Force failures
echo "[1] Setting product-service to ERROR mode"
curl -sf -X POST "$PRODUCT_URL/admin/mode/error"
echo ""

# 2. Send enough calls to open the circuit
echo "[2] Sending 12 failing calls to open circuit..."
for i in $(seq 1 12); do
    printf "  Call %-2d → " "$i"
    curl -sf "$ORDER_URL/orders/products" > /dev/null && echo "fallback OK" || echo "error"
    sleep 0.2
done

# 3. Check health endpoint
echo ""
echo "[3] Circuit Breaker state via Actuator:"
curl -sf "$ORDER_URL/actuator/health" | python3 -m json.tool 2>/dev/null | grep -A5 "circuitBreakers"

# 4. Time a call with open circuit (should be instant)
echo ""
echo "[4] Timing a call with OPEN circuit (should be <50ms):"
time curl -sf "$ORDER_URL/orders/products" > /dev/null

# 5. Restore and wait for recovery
echo ""
echo "[5] Restoring product-service, waiting 12s for HALF_OPEN..."
curl -sf -X POST "$PRODUCT_URL/admin/mode/normal"
sleep 12

echo "[6] State after recovery:"
curl -sf "$ORDER_URL/actuator/health" | python3 -m json.tool 2>/dev/null | grep -A5 "circuitBreakers"
