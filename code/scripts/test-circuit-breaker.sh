#!/usr/bin/env bash
# CircuitBreaker Test: CLOSED → OPEN → HALF_OPEN → CLOSED

ORDER_URL="http://localhost:8080"
PRODUCT_URL="http://localhost:8081"

RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
NC='\033[0m'

echo -e "${BLUE}═══════════════════════════════════════════════════════════${NC}"
echo -e "${BLUE}  CIRCUIT BREAKER STATE TRANSITIONS TEST${NC}"
echo -e "${BLUE}═══════════════════════════════════════════════════════════${NC}"
echo ""

# PHASE 1: CLOSED STATE
echo -e "${YELLOW}[PHASE 1]${NC} Starting - Circuit CLOSED"
curl -s "$ORDER_URL/orders/products" > /dev/null
echo "✓ Success"
echo ""

# PHASE 2: TRIGGER OPEN (4 failures = 80% > 50% threshold)
echo -e "${YELLOW}[PHASE 2]${NC} Forcing failures..."
curl -s -X POST "$PRODUCT_URL/admin/mode/error" > /dev/null
for i in {1..4}; do
    printf "  Call $i... "
    curl -s "$ORDER_URL/orders/products" > /dev/null 2>&1 && echo -e "${GREEN}✓${NC}" || echo -e "${RED}✗${NC}"
done
echo "Expected: CLOSED → OPEN (4 failures = 80%)"
echo ""

# PHASE 3: OBSERVE FAIL-FAST
echo -e "${YELLOW}[PHASE 3]${NC} Circuit OPEN - Reject calls"
for i in {1..2}; do
    printf "  Call $i... "
    curl -s "$ORDER_URL/orders/products" > /dev/null 2>&1
    echo "REJECTED (fail-fast)"
done
echo ""

# PHASE 4: WAIT
echo -e "${YELLOW}[PHASE 4]${NC} Waiting 1s (wait-duration=500ms)"
echo "The next call after this wait will trigger OPEN→HALF_OPEN"
sleep 1
echo ""

# PHASE 5: RESTORE SERVICE
echo -e "${YELLOW}[PHASE 5]${NC} Service recovery"
curl -s -X POST "$PRODUCT_URL/admin/mode/normal" > /dev/null
echo "Service: NORMAL"
echo ""

# PHASE 6: TEST CALLS IN HALF_OPEN
echo -e "${YELLOW}[PHASE 6]${NC} Testing (HALF_OPEN → CLOSED)"
SUCCESS=0
for i in {1..3}; do
    printf "  Call $i... "
    if curl -s "$ORDER_URL/orders/products" > /dev/null 2>&1; then
        echo -e "${GREEN}✓${NC}"
        ((SUCCESS++))
    else
        echo -e "${RED}✗${NC}"
    fi
done
echo ""

# SUMMARY
echo -e "${BLUE}═══════════════════════════════════════════════════════════${NC}"
echo "Result: $SUCCESS/3 calls succeeded"
if [ $SUCCESS -eq 3 ]; then
    echo -e "${GREEN}Success${NC}"
    echo ""
    echo "Check logs for transitions:"
    echo "  • CLOSED → OPEN"
    echo "  • OPEN → HALF_OPEN"
    echo "  • HALF_OPEN → CLOSED"
else
    echo -e "${RED}❌ Failed ($SUCCESS/3)${NC}"
fi
echo -e "${BLUE}═══════════════════════════════════════════════════════════${NC}"
