#!/usr/bin/env bash
# Retry Test
#
# Retry is applied to:
#   GET /orders/products -> ProductServiceFacade#getAllProducts()
#
# Config:
#   max-attempts=3 means 3 total attempts:
#     1 initial call + 2 retries
#   wait-duration=500ms with exponential multiplier=2:
#     wait 500ms before retry #1
#     wait 1000ms before retry #2

set -u

ORDER_URL="${ORDER_URL:-http://localhost:8080}"
PRODUCT_URL="${PRODUCT_URL:-http://localhost:8081}"

MAX_ATTEMPTS=3
EXPECTED_RETRIES=2
EXPECTED_BACKOFF="500ms + 1000ms"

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
echo -e "${BLUE}  RETRY PATTERN TEST${NC}"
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
echo "Setting product-service to NORMAL..."
curl -sf -X POST "$PRODUCT_URL/admin/mode/normal" > /dev/null
sleep 1

echo "Warming circuit breaker and product cache with successful calls..."
for _ in 1 2 3 4 5; do
    curl -sf "$ORDER_URL/orders/products" > /dev/null 2>&1 || true
    sleep 0.05
done
echo -e "${GREEN}✓ Ready${NC}"
echo ""

echo -e "${YELLOW}[3] Forcing product-service errors${NC}"
curl -sf -X POST "$PRODUCT_URL/admin/mode/error" > /dev/null
echo "Now product-service returns HTTP 500."
echo ""

echo -e "${YELLOW}[4] Sending one request through order-service${NC}"
echo "Endpoint: GET /orders/products"
echo "Expected retry behavior:"
echo "  - $MAX_ATTEMPTS total attempts to product-service"
echo "  - $EXPECTED_RETRIES retry events in order-service logs"
echo "  - backoff waits: $EXPECTED_BACKOFF"
echo ""

START_MS=$(date +%s%3N)
HTTP_CODE=$(curl -s -o "$RESULT_FILE" -w "%{http_code}" "$ORDER_URL/orders/products")
END_MS=$(date +%s%3N)
ELAPSED_MS=$((END_MS - START_MS))

curl -sf -X POST "$PRODUCT_URL/admin/mode/normal" > /dev/null 2>&1 || true

echo -e "${YELLOW}[5] Result${NC}"
echo "HTTP code from order-service: $HTTP_CODE"
echo "Elapsed time:                 ${ELAPSED_MS}ms"
echo ""

if [ "$HTTP_CODE" = "200" ]; then
    echo -e "${GREEN}✓ order-service returned a fallback response${NC}"
else
    echo -e "${RED}✗ unexpected HTTP code: $HTTP_CODE${NC}"
fi

echo ""
echo "Important: HTTP 200 is expected here because getAllProducts() returns cached data as fallback."
echo "The retry pattern is verified in the logs, not by the HTTP status."
echo ""
echo "Expected logs:"
echo "  Retry [productService] attempt #1 after error: Product service returned HTTP 500"
echo "  Retry [productService] attempt #2 after error: Product service returned HTTP 500"
echo "  Retry [productService] exhausted all 3 attempts. Last error: Product service returned HTTP 500"
echo ""

if [ "$ELAPSED_MS" -ge 1000 ]; then
    echo -e "${GREEN}Retry timing is visible${NC}"
    echo "The request took long enough to include retry backoff."
else
    echo -e "${RED}❌ Retry timing was not clearly visible${NC}"
    echo "Check that order-service was rebuilt and the circuit breaker was CLOSED before running the test."
fi

echo -e "${BLUE}═══════════════════════════════════════════════════════════${NC}"
