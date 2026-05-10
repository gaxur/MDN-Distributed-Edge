#!/usr/bin/env bash
# Bulkhead Test
#
# The bulkhead is applied when creating orders:
#   POST /orders -> OrderService -> ProductServiceFacade#getProduct()
#
# It is NOT applied to:
#   GET /orders/products

set -u # Treat unset variables as errors

ORDER_URL="${ORDER_URL:-http://localhost:8080}"
PRODUCT_URL="${PRODUCT_URL:-http://localhost:8081}"

# Match this with resilience4j.bulkhead.instances.productService.max-concurrent-calls.
BULKHEAD_LIMIT=5

# Send more requests than the bulkhead allows.
# With max-concurrent-calls=5, around 5 can enter and around 5 should be rejected.
TOTAL_REQUESTS=10

# Requests rejected by Bulkhead return quickly. Requests admitted wait for the
# slow product-service call and then hit the 3s TimeLimiter fallback.
FAST_REJECT_THRESHOLD_MS=1500

GREEN='\033[0;32m'
RED='\033[0;31m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
NC='\033[0m'

RESULT_DIR="$(mktemp -d)"

cleanup() {
    curl -sf -X POST "$PRODUCT_URL/admin/mode/normal" > /dev/null 2>&1 || true
    rm -rf "$RESULT_DIR"
}
trap cleanup EXIT

echo -e "${BLUE}═══════════════════════════════════════════════════════════${NC}"
echo -e "${BLUE}  BULKHEAD PATTERN TEST${NC}"
echo -e "${BLUE}═══════════════════════════════════════════════════════════${NC}"
echo ""

echo -e "${YELLOW}[1] Checking services${NC}"
curl -sf "$ORDER_URL/actuator/health" > /dev/null || {
    echo -e "${RED}order-service is not reachable at $ORDER_URL${NC}"
    exit 1
}
curl -sf "$PRODUCT_URL/actuator/health" > /dev/null || {
    echo -e "${RED}product-service is not reachable at $PRODUCT_URL${NC}"
    exit 1
}
echo -e "${GREEN}✓ Services are up${NC}"
echo ""

echo -e "${YELLOW}[2] Preparing test${NC}"
echo "Setting product-service to NORMAL first, so the circuit breaker is not noisy..."
curl -sf -X POST "$PRODUCT_URL/admin/mode/normal" > /dev/null
sleep 1

for _ in 1 2 3 4 5; do
    curl -sf "$ORDER_URL/orders/products" > /dev/null 2>&1 || true
done

echo "Setting product-service to SLOW mode..."
curl -sf -X POST "$PRODUCT_URL/admin/mode/slow" > /dev/null
echo "Each product lookup now takes 5s."
echo ""

echo -e "${YELLOW}[3] Sending $TOTAL_REQUESTS concurrent order requests${NC}"
echo "Bulkhead limit: $BULKHEAD_LIMIT concurrent calls"
echo "Expected:"
echo "  - about $BULKHEAD_LIMIT requests enter the bulkhead and wait"
echo "  - about $((TOTAL_REQUESTS - BULKHEAD_LIMIT)) requests are rejected fast by Bulkhead"
echo ""

for i in $(seq 1 "$TOTAL_REQUESTS"); do
    (
        START_MS=$(date +%s%3N)

        HTTP_CODE=$(
            curl -s -o "$RESULT_DIR/response-$i.json" -w "%{http_code}" \
                -X POST "$ORDER_URL/orders" \
                -H "Content-Type: application/json" \
                -d '{"productId":"p1","quantity":1}'
        )

        END_MS=$(date +%s%3N)
        ELAPSED_MS=$((END_MS - START_MS))

        STATUS=$(grep -o '"status":"[^"]*"' "$RESULT_DIR/response-$i.json" | cut -d '"' -f 4)
        STATUS="${STATUS:-NO_STATUS}"

        echo "$HTTP_CODE $ELAPSED_MS $STATUS" > "$RESULT_DIR/result-$i.txt"
    ) &
done

wait

curl -sf -X POST "$PRODUCT_URL/admin/mode/normal" > /dev/null 2>&1 || true

echo -e "${YELLOW}[4] Results${NC}"
printf '%-8s %-8s %-18s %-22s %s\n' "Req" "HTTP" "Time" "Order status" "Meaning"
printf '%-8s %-8s %-18s %-22s %s\n' "---" "----" "----" "------------" "-------"

FAST_REJECTED=0
ADMITTED=0
ERRORS=0

for i in $(seq 1 "$TOTAL_REQUESTS"); do
    read -r HTTP_CODE ELAPSED_MS STATUS < "$RESULT_DIR/result-$i.txt"

    if [ "$HTTP_CODE" != "200" ]; then
        MEANING="HTTP_ERROR"
        ((ERRORS++))
    elif [ "$ELAPSED_MS" -lt "$FAST_REJECT_THRESHOLD_MS" ]; then
        MEANING="BULKHEAD_FAST"
        ((FAST_REJECTED++))
    else
        MEANING="ADMITTED_TIMEOUT"
        ((ADMITTED++))
    fi

    printf '%-8s %-8s %-18s %-22s %s\n' "#$i" "$HTTP_CODE" "${ELAPSED_MS}ms" "$STATUS" "$MEANING"
done

echo ""
echo "Summary:"
echo "  Entered bulkhead:        $ADMITTED"
echo "  Rejected fast:           $FAST_REJECTED"
echo "  HTTP errors:             $ERRORS"
echo ""

if [ "$FAST_REJECTED" -gt 0 ] && [ "$ADMITTED" -gt 0 ] && [ "$ERRORS" -eq 0 ]; then
    echo -e "${GREEN} Bulkhead visible${NC}"
    echo "You should also see this in logs:"
    echo "  docker compose logs order-service | grep 'BULKHEAD FULL'"
else
    echo -e "${RED}❌ Bulkhead was not clearly visible${NC}"
    echo "Check that max-concurrent-calls is $BULKHEAD_LIMIT and order-service was rebuilt after config changes."
fi

echo -e "${BLUE}═══════════════════════════════════════════════════════════${NC}"
