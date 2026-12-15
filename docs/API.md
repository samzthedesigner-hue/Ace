# ACE backend API

Base: https://ace.<your-subdomain>.workers.dev (Cloudflare Worker + D1; optional Supabase backup)

## Authentication
- Owner: `Authorization: Bearer <ACE key>` (created by the app, kept in its Vault).
- Agent key: created in the app (30 days), stored only as a SHA-256 hash, revocable.
- AI apps (OAuth 2.1 + PKCE S256): /.well-known/oauth-protected-resource,
  /.well-known/oauth-authorization-server, POST /register, GET/POST /authorize, POST /token.
  Approval needs a one-time pairing code (10 minutes) created in the app. Access tokens last
  1 hour and are refreshed with a rotating refresh token.
- Kaggle telemetry: per-run token (HMAC of the run ID); it can only write that run's events.

## REST API (agent key or OAuth bearer token)
- OpenAPI schema: GET /openapi.json (public schema; API operations still require authentication).
- GET /v1/runs
- GET /v1/runs/{run_id}
- GET /v1/runs/{run_id}/events?after={event_id}
- GET /v1/events?after={event_id}&run_id={optional}
- GET /v1/scripts
- GET /v1/scripts/{id}
- POST /v1/scripts with JSON {"name":"training.py","content":"..."}
- GET /v1/datasets?search={query}
- GET /v1/datasets/domains
- GET /v1/datasets/from-models?search={query}
- POST /v1/runs with JSON {"script_id":"...","datasets":[{"type":"hf","id":"org/dataset"}],"hardware":"cpu","files":{},"max_gb":10}
- Send credentials as `Authorization: Bearer <ACE agent key or OAuth access token>`.
- Create an agent key in ACE using **Create agent key**. Agent keys have the scopes listed below and can be revoked under Connected agents. OAuth tokens are also accepted.
- Agent training submissions are created as `pending_approval`; the owner must approve them in ACE.
- Successful responses use a `data` property. Errors use `error` and an appropriate HTTP status.

## Existing endpoints (preserved)
- GET /health
- POST /api      body {"op": "...", "args": {...}}  -> {"result": ...}
- POST /mcp      MCP JSON-RPC (initialize, ping, tools/list, tools/call)
- POST /ingest   Kaggle telemetry (per-run token)

## Operations and scopes
status:read    status {run_id}
history:read   runs
logs:read      events {run_id?, after}, sync {after}
scripts:read   scripts, script {id}
scripts:write  save_script {name, content}
datasets:read  search_datasets {q}, browse {domain}, domains, datasets_from_models {q}
train:submit   submit {script_id, datasets[], hardware cpu|t4|p100, files{}, max_gb, run_id?}
               Agents: the run waits in pending_approval until the owner approves
               (unless the key also has train:auto).
owner only     approve, reject, pair, create_agent, agents, revoke_agent, upload_start,
               upload_finish, backup_status, backup_now, restore, selftest

Agents can never run shell commands or touch the phone's files: only the operations above exist.

## Datasets
{"type":"hf","id":"org/name"} | {"type":"kaggle","id":"user/slug"} | {"type":"url","id":"https://..."}
Acquisition happens on Kaggle before the script starts. Hugging Face licence and gated status are
recorded in a dataset_info event; gated datasets need an HF token with access.

## Run statuses
pending_approval, submitting, queued, running, completed, failed, dataset_failed,
submit_failed, interrupted, rejected

## Event types
job_submitted, job_queued, progress, dataset_info, training_started, log, metric, checkpoint,
output, completed, failed, dataset_failed.
Failure events carry kind: training | dataset | authentication | backend.

## What the training script sees
Environment: ACE_RUN_ID, ACE_DATA_DIR, ACE_MANIFEST (JSON list with each dataset's local path),
ACE_OUTPUT_DIR, ACE_HARDWARE. Print "step N/M ... loss X" or "ACE_METRIC {json}" to report metrics.
Lines containing "saved" or "checkpoint" are recorded as checkpoint events.
