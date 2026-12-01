#!/usr/bin/env bash
set -euo pipefail

# End-to-end verification across all 6 microservices running in Docker Compose.
RUN_SUFFIX=$(printf "%04d" $(( ($(date +%s) + RANDOM) % 10000 )))
TMP_DIR=".tmp-e2e-$$"
mkdir -p "$TMP_DIR"
trap 'rm -rf "$TMP_DIR"' EXIT

TMP_PDF="$TMP_DIR/sample-doc.pdf"
printf '%%PDF-1.4\n1 0 obj << /Type /Catalog >> endobj\n%%EOF\n' > "$TMP_PDF"

json_str() {
  local json="$1"
  local key="$2"
  printf '%s' "$json" | tr -d '\r\n' | grep -oE "\"$key\":\"[^\"]+\"" | head -n 1 | cut -d'"' -f4
}

json_num() {
  local json="$1"
  local key="$2"
  printf '%s' "$json" | tr -d '\r\n' | grep -oE "\"$key\":[0-9]+" | head -n 1 | cut -d':' -f2
}

compute_inn10() {
  local p="$1"
  local -a w=(2 4 10 3 5 9 4 6 8)
  local s=0 i
  for i in 0 1 2 3 4 5 6 7 8; do
    s=$(( s + 10#${p:i:1} * w[i] ))
  done
  _CHK_RES="${p}$(( (s % 11) % 10 ))"
}

compute_inn12() {
  local p="$1"
  local -a w11=(7 2 4 10 3 5 9 4 6 8)
  local -a w12=(3 7 2 4 10 3 5 9 4 6 8)
  local s11=0 s12=0 i c11 p11
  for i in 0 1 2 3 4 5 6 7 8 9; do
    s11=$(( s11 + 10#${p:i:1} * w11[i] ))
  done
  c11=$(( (s11 % 11) % 10 ))
  p11="${p}${c11}"
  for i in 0 1 2 3 4 5 6 7 8 9 10; do
    s12=$(( s12 + 10#${p11:i:1} * w12[i] ))
  done
  _CHK_RES="${p11}$(( (s12 % 11) % 10 ))"
}

compute_ogrn13() {
  local p="$1"
  printf '%s%d\n' "$p" $(( (10#$p % 11) % 10 ))
}

compute_ogrnip15() {
  local p="$1"
  printf '%s%d\n' "$p" $(( (10#$p % 13) % 10 ))
}

find_clean_inn10() {
  local seed="$1"
  local idx prefix
  for ((idx = 0; idx < 100; idx++)); do
    printf -v prefix "771%s%02d" "$seed" "$idx"
    compute_inn10 "$prefix"
    if [[ ! "$_CHK_RES" =~ (555|666|777|999|0000)$ ]]; then
      printf '%s\n' "$_CHK_RES"
      return 0
    fi
  done
  echo "[FAIL] Failed to derive clean 10-digit INN" >&2
  return 1
}

find_inn10_ending_555() {
  local seed3="$1"
  local idx prefix
  for ((idx = 0; idx < 100; idx++)); do
    printf -v prefix "77%s%02d55" "$seed3" "$idx"
    compute_inn10 "$prefix"
    if [[ "$_CHK_RES" == *555 ]]; then
      printf '%s\n' "$_CHK_RES"
      return 0
    fi
  done
  echo "[FAIL] Failed to derive 10-digit INN ending 555" >&2
  return 1
}

find_inn12_ending_555() {
  local seed="$1"
  local outer idx prefix
  for outer in 0 1 2 3 4 5 6 7 8 9; do
    for ((idx = 0; idx < 1000; idx++)); do
      printf -v prefix "5%d%s%03d5" "$outer" "$seed" "$idx"
      compute_inn12 "$prefix"
      if [[ "$_CHK_RES" == *555 ]]; then
        printf '%s\n' "$_CHK_RES"
        return 0
      fi
    done
  done
  echo "[FAIL] Failed to derive 12-digit INN ending 555" >&2
  return 1
}

wait_for_health() {
  local name="$1"
  local url="$2"
  for _ in $(seq 1 30); do
    if curl -sf "$url" | grep -q '"status":"UP"'; then
      echo "[OK] $name healthy ($url)"
      return 0
    fi
    sleep 2
  done
  echo "[FAIL] $name failed health check at $url"
  exit 1
}

wait_for_dossier() {
  local deal_id="$1"
  for _ in $(seq 1 30); do
    if resp=$(curl -sf -H "X-User-Role: ROLE_MANAGER" -H "X-User-Tab: MGR001" \
        "http://localhost:8083/api/v1/dossiers/$deal_id" 2>/dev/null); then
      echo "$resp"
      return 0
    fi
    sleep 1
  done
  echo "[FAIL] Dossier not initialized in time for dealId=$deal_id" >&2
  return 1
}

wait_for_deal_status() {
  local deal_id="$1"
  local expected_status="$2"
  for _ in $(seq 1 40); do
    local resp
    resp=$(curl -sf -H "X-User-Role: ROLE_ANALYST" -H "X-User-Tab: ANL001" \
      "http://localhost:8082/api/v1/deals/$deal_id")
    local actual_status
    actual_status=$(json_str "$resp" "status")
    if [ "$actual_status" = "$expected_status" ]; then
      echo "$resp"
      return 0
    fi
    sleep 1
  done
  echo "[FAIL] Deal $deal_id did not reach status=$expected_status in time" >&2
  curl -s -H "X-User-Role: ROLE_ANALYST" "http://localhost:8082/api/v1/deals/$deal_id" >&2
  return 1
}

wait_for_abs_deal() {
  local deal_id="$1"
  for _ in $(seq 1 30); do
    if curl -sf "http://localhost:8085/mock/abs/received-deals" | grep -q "$deal_id"; then
      return 0
    fi
    sleep 1
  done
  echo "[FAIL] DealClosedEvent for $deal_id not observed in external-mocks-service ABS" >&2
  return 1
}

upload_doc() {
  local deal_id="$1"
  local doc_type="$2"
  local signer_inn="$3"
  curl -sf -X POST "http://localhost:8083/api/v1/dossiers/$deal_id/documents" \
    -H "X-User-Role: ROLE_MANAGER" \
    -H "X-User-Tab: MGR001" \
    -F "docType=$doc_type" \
    -F "file=@$TMP_PDF;type=application/pdf" \
    -F "signatureBase64=VEVTVF9TSUdOQVRVUkU=" \
    -F "signerInn=$signer_inn"
}

echo "=== Verifying health of all 6 microservices ==="
wait_for_health "client-profile-service" "http://localhost:8081/actuator/health"
wait_for_health "deal-application-service" "http://localhost:8082/actuator/health"
wait_for_health "document-vault-service" "http://localhost:8083/actuator/health"
wait_for_health "integration-gateway-service" "http://localhost:8084/actuator/health"
wait_for_health "external-mocks-service" "http://localhost:8085/actuator/health"
wait_for_health "reporting-export-service" "http://localhost:8086/actuator/health"

# ------------------------------------------------------------------------------
# Scenario A: Happy Path Legal Entity
# ------------------------------------------------------------------------------
echo ""
echo "=== Scenario A: Happy Path Legal Entity ==="
LE_A_INN=$(find_clean_inn10 "$RUN_SUFFIX")
LE_A_OGRN=$(compute_ogrn13 "10277${RUN_SUFFIX}011")
CLIENT_A_JSON=$(curl -sf -X POST "http://localhost:8081/api/v1/clients" \
  -H "Content-Type: application/json" \
  -H "X-User-Role: ROLE_MANAGER" \
  -H "X-User-Tab: MGR001" \
  -d "{
    \"entityType\": \"LEGAL_ENTITY\",
    \"inn\": \"$LE_A_INN\",
    \"ogrn\": \"$LE_A_OGRN\",
    \"kpp\": \"771001001\",
    \"fullName\": \"AO Alpha Corporate Finance $RUN_SUFFIX\",
    \"shortName\": \"Alpha Corp $RUN_SUFFIX\",
    \"okvedMain\": \"64.19\",
    \"segment\": \"LARGE\",
    \"riskLevel\": \"LOW\",
    \"departmentCode\": \"CORP-MSK\"
  }")
CLIENT_A_ID=$(json_str "$CLIENT_A_JSON" "clientId")
echo "Created Legal Entity clientId=$CLIENT_A_ID"

DEAL_A_JSON=$(curl -sf -X POST "http://localhost:8082/api/v1/deals" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: e2e-deal-a-${RUN_SUFFIX}" \
  -H "X-User-Role: ROLE_MANAGER" \
  -H "X-User-Tab: MGR001" \
  -d "{
    \"clientId\": \"$CLIENT_A_ID\",
    \"productType\": \"CREDIT_LINE\",
    \"requestedAmount\": 25000000.00,
    \"currency\": \"RUB\",
    \"termMonths\": 24
  }")
DEAL_A_ID=$(json_str "$DEAL_A_JSON" "dealId")
echo "Created Deal A dealId=$DEAL_A_ID status=$(json_str "$DEAL_A_JSON" "status")"

wait_for_dossier "$DEAL_A_ID" >/dev/null
upload_doc "$DEAL_A_ID" "CHARTER" "$LE_A_INN" >/dev/null
upload_doc "$DEAL_A_ID" "BALANCE_SHEET" "$LE_A_INN" >/dev/null
DOSSIER_A_READY=$(upload_doc "$DEAL_A_ID" "DIRECTOR_PASSPORT" "$LE_A_INN")
[ "$(json_str "$DOSSIER_A_READY" "dossierStatus")" = "READY" ] || { echo "Expected READY dossier"; exit 1; }
echo "Dossier A reached READY; waiting for automated verification -> SIGNING"

DEAL_A_SIGNING=$(wait_for_deal_status "$DEAL_A_ID" "SIGNING")
VER_A=$(json_num "$DEAL_A_SIGNING" "version")
echo "Deal A transitioned to SIGNING (version=$VER_A)"

DEAL_A_CLOSED=$(curl -sf -X PATCH "http://localhost:8082/api/v1/deals/$DEAL_A_ID/status" \
  -H "Content-Type: application/json" \
  -H "X-User-Role: ROLE_MANAGER" \
  -H "X-User-Tab: MGR001" \
  -d "{
    \"targetStatus\": \"CLOSED_WON\",
    \"expectedVersion\": $VER_A,
    \"approvedAmount\": 25000000.00,
    \"comment\": \"Client signed credit agreement\"
  }")
[ "$(json_str "$DEAL_A_CLOSED" "status")" = "CLOSED_WON" ] || { echo "Expected CLOSED_WON"; exit 1; }
wait_for_abs_deal "$DEAL_A_ID"
echo "[PASS] Scenario A completed: DealClosedEvent delivered to ABS"

# ------------------------------------------------------------------------------
# Scenario B: Individual Entrepreneur + SPARK Warning -> Manual Review
# ------------------------------------------------------------------------------
echo ""
echo "=== Scenario B: Individual Entrepreneur + SPARK Warning -> Manual Review ==="
IE_B_INN=$(find_inn12_ending_555 "$RUN_SUFFIX")
IE_B_OGRN=$(compute_ogrnip15 "3045001${RUN_SUFFIX}123")
CLIENT_B_JSON=$(curl -sf -X POST "http://localhost:8081/api/v1/clients" \
  -H "Content-Type: application/json" \
  -H "X-User-Role: ROLE_MANAGER" \
  -H "X-User-Tab: MGR001" \
  -d "{
    \"entityType\": \"IE\",
    \"inn\": \"$IE_B_INN\",
    \"ogrn\": \"$IE_B_OGRN\",
    \"lastName\": \"Sidorov\",
    \"firstName\": \"Alexey\",
    \"middleName\": \"Petrovich\",
    \"birthDate\": \"1986-07-22\",
    \"okvedMain\": \"47.11\",
    \"segment\": \"SME\",
    \"riskLevel\": \"MEDIUM\",
    \"departmentCode\": \"SME-MSK\"
  }")
CLIENT_B_ID=$(json_str "$CLIENT_B_JSON" "clientId")
echo "Created IE clientId=$CLIENT_B_ID"

DEAL_B_JSON=$(curl -sf -X POST "http://localhost:8082/api/v1/deals" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: e2e-deal-b-${RUN_SUFFIX}" \
  -H "X-User-Role: ROLE_MANAGER" \
  -H "X-User-Tab: MGR001" \
  -d "{
    \"clientId\": \"$CLIENT_B_ID\",
    \"productType\": \"CREDIT_LINE\",
    \"requestedAmount\": 4000000.00,
    \"currency\": \"RUB\",
    \"termMonths\": 12
  }")
DEAL_B_ID=$(json_str "$DEAL_B_JSON" "dealId")
echo "Created Deal B dealId=$DEAL_B_ID"

wait_for_dossier "$DEAL_B_ID" >/dev/null
upload_doc "$DEAL_B_ID" "IE_PASSPORT" "$IE_B_INN" >/dev/null
upload_doc "$DEAL_B_ID" "EGRIP_EXTRACT" "$IE_B_INN" >/dev/null
upload_doc "$DEAL_B_ID" "TAX_DECLARATION" "$IE_B_INN" >/dev/null
echo "IE Dossier B reached READY; waiting for SPARK WARNING -> UNDERWRITING"

DEAL_B_UW=$(wait_for_deal_status "$DEAL_B_ID" "UNDERWRITING")
VER_B=$(json_num "$DEAL_B_UW" "version")
echo "Deal B routed to UNDERWRITING (version=$VER_B)"

DEAL_B_SIGN=$(curl -sf -X PATCH "http://localhost:8082/api/v1/deals/$DEAL_B_ID/status" \
  -H "Content-Type: application/json" \
  -H "X-User-Role: ROLE_ANALYST" \
  -H "X-User-Tab: ANL001" \
  -d "{
    \"targetStatus\": \"SIGNING\",
    \"expectedVersion\": $VER_B,
    \"approvedAmount\": 3500000.00,
    \"comment\": \"Manual underwriting approved with reduced limit\"
  }")
VER_B2=$(json_num "$DEAL_B_SIGN" "version")

DEAL_B_CLOSED=$(curl -sf -X PATCH "http://localhost:8082/api/v1/deals/$DEAL_B_ID/status" \
  -H "Content-Type: application/json" \
  -H "X-User-Role: ROLE_MANAGER" \
  -H "X-User-Tab: MGR001" \
  -d "{
    \"targetStatus\": \"CLOSED_WON\",
    \"expectedVersion\": $VER_B2,
    \"approvedAmount\": 3500000.00,
    \"comment\": \"IE deal closed\"
  }")
[ "$(json_str "$DEAL_B_CLOSED" "status")" = "CLOSED_WON" ] || { echo "Expected Deal B CLOSED_WON"; exit 1; }
wait_for_abs_deal "$DEAL_B_ID"
echo "[PASS] Scenario B completed: IE manual review approved and delivered to ABS"

# ------------------------------------------------------------------------------
# Scenario C: Saga Rollback on Document Revocation
# ------------------------------------------------------------------------------
echo ""
echo "=== Scenario C: Saga Rollback on Document Revocation ==="
LE_C_INN=$(find_inn10_ending_555 "${RUN_SUFFIX:1:3}")
LE_C_OGRN=$(compute_ogrn13 "10377${RUN_SUFFIX}012")
CLIENT_C_JSON=$(curl -sf -X POST "http://localhost:8081/api/v1/clients" \
  -H "Content-Type: application/json" \
  -H "X-User-Role: ROLE_MANAGER" \
  -H "X-User-Tab: MGR001" \
  -d "{
    \"entityType\": \"LEGAL_ENTITY\",
    \"inn\": \"$LE_C_INN\",
    \"ogrn\": \"$LE_C_OGRN\",
    \"kpp\": \"772001001\",
    \"fullName\": \"OOO Omega Logistics $RUN_SUFFIX\",
    \"shortName\": \"Omega LLC $RUN_SUFFIX\",
    \"okvedMain\": \"49.41\",
    \"segment\": \"MID\",
    \"riskLevel\": \"MEDIUM\",
    \"departmentCode\": \"CORP-MSK\"
  }")
CLIENT_C_ID=$(json_str "$CLIENT_C_JSON" "clientId")

DEAL_C_JSON=$(curl -sf -X POST "http://localhost:8082/api/v1/deals" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: e2e-deal-c-${RUN_SUFFIX}" \
  -H "X-User-Role: ROLE_MANAGER" \
  -H "X-User-Tab: MGR001" \
  -d "{
    \"clientId\": \"$CLIENT_C_ID\",
    \"productType\": \"CREDIT_LINE\",
    \"requestedAmount\": 12000000.00,
    \"currency\": \"RUB\",
    \"termMonths\": 18
  }")
DEAL_C_ID=$(json_str "$DEAL_C_JSON" "dealId")
echo "Created Deal C dealId=$DEAL_C_ID"

wait_for_dossier "$DEAL_C_ID" >/dev/null
upload_doc "$DEAL_C_ID" "CHARTER" "$LE_C_INN" >/dev/null
upload_doc "$DEAL_C_ID" "BALANCE_SHEET" "$LE_C_INN" >/dev/null
upload_doc "$DEAL_C_ID" "DIRECTOR_PASSPORT" "$LE_C_INN" >/dev/null

wait_for_deal_status "$DEAL_C_ID" "UNDERWRITING" >/dev/null
echo "Deal C reached UNDERWRITING (cycle 1); revoking CHARTER..."

REVOKED_DOSSIER=$(curl -sf -X DELETE \
  "http://localhost:8083/api/v1/dossiers/$DEAL_C_ID/documents/CHARTER?reason=Expired+charter" \
  -H "X-User-Role: ROLE_ANALYST" \
  -H "X-User-Tab: ANL001")
[ "$(json_str "$REVOKED_DOSSIER" "dossierStatus")" = "INCOMPLETE" ] || { echo "Expected INCOMPLETE dossier"; exit 1; }
[ "$(json_num "$REVOKED_DOSSIER" "verificationCycleId")" = "2" ] || { echo "Expected dossier cycle 2"; exit 1; }

DEAL_C_ROLLED_BACK=$(wait_for_deal_status "$DEAL_C_ID" "DOCS_PENDING")
DEAL_C_CYCLE=$(json_num "$DEAL_C_ROLLED_BACK" "verificationCycleId")
[ "$DEAL_C_CYCLE" = "2" ] || { echo "Expected deal cycle=2 after rollback, got $DEAL_C_CYCLE"; exit 1; }
echo "[PASS] Scenario C completed: Deal C rolled back to DOCS_PENDING with verificationCycleId=2"

# ------------------------------------------------------------------------------
# Reporting Verification (Excel Export + Funnel Analytics)
# ------------------------------------------------------------------------------
echo ""
echo "=== Verifying Streaming Excel Export & Funnel Analytics ==="
XLSX_FILE="$TMP_DIR/deals-report.xlsx"
curl -sf -H "X-User-Role: ROLE_ANALYST" -H "X-User-Tab: ANL001" \
  "http://localhost:8086/api/v1/reports/deals/export" -o "$XLSX_FILE"
MAGIC=$(head -c 2 "$XLSX_FILE")
[ "$MAGIC" = "PK" ] || { echo "Downloaded export is not a valid XLSX ZIP file"; exit 1; }
SIZE=$(wc -c < "$XLSX_FILE" | tr -d ' ')
[ "$SIZE" -gt 1000 ] || { echo "Downloaded XLSX unexpectedly small ($SIZE bytes)"; exit 1; }

FUNNEL_JSON=$(curl -sf -H "X-User-Role: ROLE_ANALYST" "http://localhost:8086/api/v1/reports/funnel")
TOTAL_DEALS=$(json_num "$FUNNEL_JSON" "totalDeals")
[ "$TOTAL_DEALS" -ge 3 ] || { echo "Expected at least 3 deals in funnel, got $TOTAL_DEALS"; exit 1; }

echo "[PASS] Excel export valid ($SIZE bytes, magic=$MAGIC) and funnel totalDeals=$TOTAL_DEALS"
echo ""
echo "ALL E2E SCENARIOS (A, B, C + REPORTING) PASSED SUCCESSFULLY!"
