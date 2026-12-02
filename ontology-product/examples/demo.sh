#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
BASE="${BASE_URL:-http://localhost:8080}"
curl -fsS -H 'X-Actor-Id: leader-l03' "$BASE/api/ontology"
printf '\n--- MES故障事件 ---\n'
curl -fsS -H 'X-Actor-Id: mes-demo' -H 'Content-Type: application/json' -d @event.json "$BASE/api/events/mes"
printf '\n--- DSL查询 ---\n'
curl -fsS -H 'X-Actor-Id: leader-l03' -H 'Content-Type: application/json' -d @query.json "$BASE/api/query"
printf '\n--- 规则证据及建议 ---\n'
curl -fsS -H 'X-Actor-Id: leader-l03' "$BASE/api/equipment/E018/proposal"
printf '\n--- 调整计划并提交维修工单 ---\n'
curl -fsS -H 'X-Actor-Id: leader-l03' -H 'Content-Type: application/json' -d @resolve.json "$BASE/api/actions"
printf '\n--- 审计 ---\n'
curl -fsS -H 'X-Actor-Id: leader-l03' "$BASE/api/audit"
printf '\n'
