#!/usr/bin/env bash
# ─────────────────────────────────────────────────────────────────────────────
# M7 Resiliency Demo — Full Scenario Runner
#
# Runs all resiliency pattern scenarios in sequence.
# Watch the order-service logs in another terminal:
#   docker compose logs -f order-service
#
# Prerequisites: docker compose up --build (both services running)
# ─────────────────────────────────────────────────────────────────────────────

ORDER_URL="http://localhost:8080"
PRODUCT_URL="http://localhost:8081"

RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
CYAN='\033[0;36m'
BOLD='\033[1m'
RESET='\033[0m'

separator() {
    echo -e "\n${BLUE}━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━${RESET}"
    echo -e "${BOLD}$1${RESET}"
    echo -e "${BLUE}━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━${RESET}\n"
}

step() {
    echo -e "${CYAN}▶ $1${RESET}"
}

ok() {
    echo -e "${GREEN}✓ $1${RESET}"
}

warn() {
    echo -e "${YELLOW}⚠ $1${RESET}"
}

pause() {
    echo -e "\n${YELLOW}Press ENTER to continue to next scenario...${RESET}"
    read -r
}

# ── Check services are up ────────────────────────────────────────────────────
separator "0. Checking services are running"

if ! curl -sf "$ORDER_URL/actuator/health" > /dev/null; then
    echo -e "${RED}ERROR: order-service not reachable at $ORDER_URL${RESET}"
    echo "Run: docker compose up --build"
    exit 1
fi
ok "order-service is up"

if ! curl -sf "$PRODUCT_URL/actuator/health" > /dev/null; then
    echo -e "${RED}ERROR: product-service not reachable at $PRODUCT_URL${RESET}"
    exit 1
fi
ok "product-service is up"

# ── SCENARIO 1: Normal operation ─────────────────────────────────────────────
separator "SCENARIO 1 — Normal Operation"
step "Setting product-service to NORMAL mode"
curl -sf -X POST "$PRODUCT_URL/admin/mode/normal" && echo ""

step "Fetching products via order-service (3 calls)"
for i in 1 2 3; do
    echo "  Call $i:"
    curl -sf "$ORDER_URL/orders/products" | python3 -m json.tool --indent=2 2>/dev/null | head -20
    sleep 0.5
done
ok "All calls succeeded normally. Check order-service logs: no warnings."

pause

# ── SCENARIO 2: Timeout ──────────────────────────────────────────────────────
separator "SCENARIO 2 — Timeout Pattern"
step "Setting product-service to SLOW mode (5s delay, TimeLimiter set to 3s)"
curl -sf -X POST "$PRODUCT_URL/admin/mode/slow" && echo ""
warn "product-service will now take 5 seconds to respond"
warn "order-service TimeLimiter will cancel after 3 seconds"

step "Making 2 requests — expect TIMEOUT fallback responses"
for i in 1 2; do
    echo "  Call $i (watch for ⏱ in order-service logs):"
    curl -sf "$ORDER_URL/orders/products"
    echo ""
    sleep 1
done
ok "Fallback responses returned. Check logs for: '⏱ TIMEOUT calling product-service'"

pause

# ── SCENARIO 3: Retry ────────────────────────────────────────────────────────
separator "SCENARIO 3 — Retry Pattern"
step "Setting product-service to ERROR mode (HTTP 500)"
curl -sf -X POST "$PRODUCT_URL/admin/mode/normal" && echo ""  # reset first
sleep 1
curl -sf -X POST "$PRODUCT_URL/admin/mode/error" && echo ""
warn "product-service will now return HTTP 500"
warn "order-service will retry 3 times with exponential backoff (500ms, 1s, 2s)"

step "Making 1 request — watch for 3 retry attempts in logs"
echo "  (This will take ~3.5s for all retries to exhaust)"
curl -sf "$ORDER_URL/orders/products"
echo ""
ok "Check logs for: '🔄 Retry [productService] attempt #1', '#2', '#3'"
ok "Then: '💀 Retry exhausted all 3 attempts'"

pause

# ── SCENARIO 4: Circuit Breaker ──────────────────────────────────────────────
separator "SCENARIO 4 — Circuit Breaker (CLOSED → OPEN → HALF_OPEN → CLOSED)"
step "Keeping product-service in ERROR mode"
warn "Sending 12 requests rapidly to trigger Circuit Breaker opening"
warn "(Opens after 50% failure rate in last 10 calls)"

for i in $(seq 1 12); do
    echo -n "  Request $i: "
    RESP=$(curl -sf -w "%{http_code}" "$ORDER_URL/orders/products" -o /dev/null 2>/dev/null || echo "fallback")
    echo "$RESP"
    sleep 0.3
done

echo ""
warn "Circuit should now be OPEN. Next calls will be rejected immediately (no retry)."
step "Making 3 more calls with circuit OPEN — should be instant (fail-fast):"
for i in 1 2 3; do
    echo -n "  Fast-fail call $i: "
    time curl -sf "$ORDER_URL/orders/products" > /dev/null
done

ok "Check logs for: '⚡ CircuitBreaker [productService]: CLOSED → OPEN'"
ok "And: '🚫 CircuitBreaker OPEN — call rejected immediately'"

pause

# ── SCENARIO 5: Circuit Breaker Recovery ────────────────────────────────────
separator "SCENARIO 5 — Circuit Breaker Recovery (OPEN → HALF_OPEN → CLOSED)"
step "Restoring product-service to NORMAL mode"
curl -sf -X POST "$PRODUCT_URL/admin/mode/normal" && echo ""
ok "product-service is healthy again"

warn "Circuit stays OPEN for 10 seconds (wait-duration-in-open-state)"
warn "Waiting 12 seconds for automatic transition to HALF_OPEN..."
for i in $(seq 12 -1 1); do
    echo -ne "  \r  Waiting: ${i}s  "
    sleep 1
done
echo ""

step "Making 3 test calls (HALF_OPEN state — 3 calls allowed through)"
for i in 1 2 3; do
    echo "  Test call $i:"
    curl -sf "$ORDER_URL/orders/products" | python3 -m json.tool 2>/dev/null | grep '"name"' | head -3
    sleep 0.5
done

ok "Check logs for: 'OPEN → HALF_OPEN' then 'HALF_OPEN → CLOSED'"
ok "Circuit Breaker has self-healed!"

pause

# ── SCENARIO 6: Rate Limiter ─────────────────────────────────────────────────
separator "SCENARIO 6 — Rate Limiter"
step "Setting product-service back to NORMAL"
curl -sf -X POST "$PRODUCT_URL/admin/mode/normal" && echo ""

warn "Rate limit: 5 calls/second. Sending 10 calls rapidly..."
step "10 rapid requests in quick succession:"
for i in $(seq 1 10); do
    echo -n "  Call $i: "
    curl -sf "$ORDER_URL/orders/products" > /dev/null && echo "OK" || echo "RATE LIMITED"
    sleep 0.05  # 50ms between calls → exceeds 5/s limit
done

ok "Check logs for: '🚦 RATE LIMIT exceeded for getAllProducts'"

pause

# ── SCENARIO 7: Create Order with Resilience ────────────────────────────────
separator "SCENARIO 7 — Creating Orders with Resilience"
step "Normal order creation:"
curl -sf -X POST "$ORDER_URL/orders" \
    -H "Content-Type: application/json" \
    -d '{"productId": "p1", "quantity": 2}' | python3 -m json.tool
echo ""

step "Order creation with product-service in ERROR mode:"
curl -sf -X POST "$PRODUCT_URL/admin/mode/error" && echo ""
curl -sf -X POST "$ORDER_URL/orders" \
    -H "Content-Type: application/json" \
    -d '{"productId": "p2", "quantity": 1}' | python3 -m json.tool
echo ""

ok "Order created with PENDING_PRODUCT_INFO status (graceful degradation)"

# ── Reset ────────────────────────────────────────────────────────────────────
separator "Reset"
curl -sf -X POST "$PRODUCT_URL/admin/mode/normal" && echo ""
ok "product-service restored to NORMAL mode"

separator "Demo Complete!"
echo -e "${GREEN}All 7 scenarios completed.${RESET}"
echo ""
echo "Key endpoints to explore:"
echo "  GET  $ORDER_URL/actuator/health       → circuit breaker state"
echo "  GET  $ORDER_URL/orders/products       → resilient product list"
echo "  POST $ORDER_URL/orders                → create order"
echo "  POST $PRODUCT_URL/admin/mode/{mode}   → change simulation mode"
echo ""
