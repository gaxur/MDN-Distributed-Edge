#!/usr/bin/env bash
# ─────────────────────────────────────────────────────────────────────────────
# test-retry.sh
# Isolates the Retry pattern: 3 attempts with exponential backoff
# ─────────────────────────────────────────────────────────────────────────────

ORDER_URL="http://localhost:8080"
PRODUCT_URL="http://localhost:8081"

echo "=== Retry Pattern Test ==="
echo "Config: max 3 attempts, 500ms/1s/2s exponential backoff"
echo ""

echo "[1] Resetting circuit breaker state (set to normal, wait for CB to close)"
curl -sf -X POST "$PRODUCT_URL/admin/mode/normal" > /dev/null
sleep 2

echo "[2] Setting product-service to ERROR mode"
curl -sf -X POST "$PRODUCT_URL/admin/mode/error"
echo ""

echo "[3] Sending 1 request — watch for 3 retry attempts in order-service logs"
echo "    Expected duration: ~3.5s (500ms + 1000ms + 2000ms waits)"
echo ""
START=$(date +%s%N)
curl -sf "$ORDER_URL/orders/products"
END=$(date +%s%N)
ELAPSED=$(( (END - START) / 1000000 ))
echo ""
echo "Total elapsed: ${ELAPSED}ms"
echo ""
echo "Expected log output:"
echo "  🔄 Retry [productService] attempt #1 after error: ..."
echo "  🔄 Retry [productService] attempt #2 after error: ..."
echo "  💀 Retry [productService] exhausted all 3 attempts"

echo ""
echo "[4] Restoring product-service"
curl -sf -X POST "$PRODUCT_URL/admin/mode/normal"
echo ""
