# ACE backend and telemetry deployment

## Architecture
- Android ACE submits the unchanged imported training.py to Kaggle.
- Kaggle acquires selected Hugging Face dataset repositories and separately configured direct HTTPS sources.
- Kaggle emits job lifecycle events and captured stdout/stderr to the Cloudflare Worker.
- The Worker authenticates Kaggle with a dedicated ingest token and writes telemetry to Supabase using a server-side service-role key.
- ACE authenticates to the Worker with its bridge token, downloads jobs/events, and stores them in its local SQLite mirror.
- Authorised chat/API clients use the same bridge-authenticated Worker endpoints and command queue.

## 1. Supabase schema
Run `supabase/ace_training_telemetry.sql` in the SQL Editor of the Supabase project connected to ACE. This creates `ace_training_jobs` and `ace_training_events`, enables RLS, and denies direct access to anon/authenticated roles. Only the Worker service-role key accesses these tables.

## 2. Cloudflare Worker secrets
From the `cloudflare/` directory, run `npx wrangler secret put NAME` for each:
- `ACE_BRIDGE_TOKEN`: long random bearer token for ACE and authorised remote chat/API clients.
- `ACE_KAGGLE_INGEST_TOKEN`: a separate long random bearer token for Kaggle telemetry only.
- `SUPABASE_URL`: the Supabase project URL.
- `SUPABASE_SERVICE_ROLE_KEY`: Supabase service-role/secret key. Worker only; never place it in ACE, Kaggle or source control.

Then deploy with `npx wrangler deploy`. The Durable Object binding and SQLite migration are in `wrangler.toml`.

## 3. Kaggle Secrets
In Kaggle notebook settings, create:
- `ACE_JOB_TOKEN`: exactly the same value as `ACE_KAGGLE_INGEST_TOKEN`.
- `HF_TOKEN`: Hugging Face read token if selected datasets are private or gated.

The Kaggle public kernel push API does not provision user secrets. Configure these once in Kaggle. The generated runner contains the Worker URL and run identifier, but never embeds either secret.

## 4. ACE Vault
In ACE's encrypted Credential Vault, configure:
- Cloudflare Worker HTTPS URL (`cfurl`).
- ACE bridge bearer token (`cfbridge`).
- Existing Kaggle username/API token and Hugging Face dataset token as required.

The Supabase service-role key is not an Android Vault field and must not be placed in the mobile app.

## 5. Endpoints
All endpoints below except the Kaggle ingest route require `Authorization: Bearer <ACE_BRIDGE_TOKEN>`.

- `GET /v1/health` — authenticated backend health.
- `GET /v1/jobs` — recent training jobs from Supabase.
- `GET /v1/events?after=<ISO-8601>` — telemetry events from Supabase.
- `GET /v1/jobs/{run}/events` — one job's events.
- `POST /v1/app/events` — ACE-originated job/status events.
- `POST /v1/commands` — queue one of the allow-listed remote actions: `check_status`, `submit_training`, `get_logs`.
- `GET /v1/commands` — inspect queued command results.
- `POST /v1/kaggle/events` — Kaggle callback; requires `Authorization: Bearer <ACE_KAGGLE_INGEST_TOKEN>`.

ACE's **SYNC TRAINING DATA FROM SUPABASE** button copies returned jobs and events into local SQLite. **VIEW LOCAL TRAINING HISTORY** displays the cached records, so a temporary phone disconnection does not erase previously synchronised history.

## 6. Operational notes
- Kaggle training continues if the phone disconnects; the Worker/Supabase path is independent of Android polling.
- The Kaggle callback token and Worker bridge token are separate.
- Do not enable public RLS policies for telemetry. Do not expose a Supabase service-role/secret key in Android, Kaggle notebook source, GitHub, or chat.
- The imported training.py bytes are written to a separate Kaggle working file and executed with runpy; ACE's acquisition/telemetry bootstrap does not edit the imported source.
- End-to-end operation is not live until the Supabase SQL is applied, all four Worker secrets are set, the Worker is deployed, and the two Kaggle secrets are configured.
