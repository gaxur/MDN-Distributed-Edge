#!/usr/bin/env bash
# TimeLimiter / Timeout Test
#
# TimeLimiter is applied to:
#   POST /orders -> ProductServiceFacade#getProduct()
#
# Config:
#   product-service slow mode = 5s delay
#   order-service TimeLimiter = 3s timeout
#
# Expected:
#   The order request returns after about 3s with PENDING_PRODUCT_INFO.

set -u

ORDER_URL="${ORDER_URL:-http://localhost:8080}"
PRODUCT_URL="${PRODUCT_URL:-http://localhost:8081}"
TIMEOUT_THRESHOLD_MS=2500

GREEN='\033[0;32m'
RED='\033[0;31m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
NC='\033[0m'

RESULT_FILE="$(mktemp)"

cleanup() {
    curl -sf -X POST "$PRODUCT_URL/admin/mode/normal" > /dev/null 2>&1 || true
    rm -f "$RESULT_FILE"
}
trap cleanup EXIT

echo -e "${BLUE}═══════════════════════════════════════════════════════════${NC}"
echo -e "${BLUE}  TIMELIMITER / TIMEOUT PATTERN TEST${NC}"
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

echo -e "${YELLOW}[2] Preparing circuit breaker${NC}"
curl -sf -X POST "$PRODUCT_URL/admin/mode/normal" > /dev/null
sleep 1

for _ in 1 2 3; do
    curl -sf "$ORDER_URL/orders/products" > /dev/null 2>&1 || true
    sleep 0.05
done
echo -e "${GREEN}✓ Circuit should be ready${NC}"
echo ""

echo -e "${YELLOW}[3] Setting product-service to SLOW${NC}"
curl -sf -X POST "$PRODUCT_URL/admin/mode/slow" > /dev/null
echo "product-service will sleep 5s, but order-service timeout is 3s."
echo ""

echo -e "${YELLOW}[4] Creating one order${NC}"
START_MS=$(date +%s%3N)
HTTP_CODE=$(
    curl -s -o "$RESULT_FILE" -w "%{http_code}" \
        -X POST "$ORDER_URL/orders" \
        -H "Content-Type: application/json" \
        -d '{"productId":"p1","quantity":1}'
)
END_MS=$(date +%s%3N)
ELAPSED_MS=$((END_MS - START_MS))

curl -sf -X POST "$PRODUCT_URL/admin/mode/normal" > /dev/null 2>&1 || true

STATUS=$(grep -o '"status":"[^"]*"' "$RESULT_FILE" | cut -d '"' -f 4)
STATUS="${STATUS:-NO_STATUS}"

echo -e "${YELLOW}[5] Result${NC}"
echo "HTTP code:    $HTTP_CODE"
echo "Elapsed time: ${ELAPSED_MS}ms"
echo "Order status: $STATUS"
echo ""

echo "Expected logs:"
echo "  TIMEOUT: product-service call for id=p1 exceeded 3-second deadline"
echo "  Order created: ..., status=PENDING_PRODUCT_INFO"
echo ""

if [ "$HTTP_CODE" = "200" ] && [ "$STATUS" = "PENDING_PRODUCT_INFO" ] && [ "$ELAPSED_MS" -ge "$TIMEOUT_THRESHOLD_MS" ]; then
    echo -e "${GREEN}Timeout visible${NC}"
    echo "The request was cut by TimeLimiter and fallback created a pending order."
else
    echo -e "${RED}❌ Timeout was not clearly visible${NC}"
    echo "Check that order-service was rebuilt and product-service entered slow mode."
fi

echo -e "${BLUE}═══════════════════════════════════════════════════════════${NC}"
