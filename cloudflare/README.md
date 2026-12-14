# ACE Cloudflare bridge

This Worker is the remote-control backend. It authenticates remote API clients, queues allow-listed commands in a Durable Object, and lets the ACE Android app poll and execute them. Results are retained in the Durable Object and can be read by an authorised remote client.

## Deploy

1. Install Wrangler and authenticate with the Cloudflare account that owns the zone/account.
2. From this directory run `npx wrangler secret put ACE_BRIDGE_TOKEN` and enter a newly generated high-entropy bridge secret. This is NOT the Cloudflare account API token.
3. Run `npx wrangler deploy`. Wrangler creates the Durable Object SQLite storage binding from the migration in wrangler.toml.
4. Copy the deployed `https://<worker>.<subdomain>.workers.dev` URL.
5. In ACE > Credential Vault, set **Cloudflare Worker HTTPS URL** to that URL and **ACE bridge access token** to the same secret. Save, then use **TEST CLOUDFLARE ACE BRIDGE**.
6. Configure an authorised ChatGPT Action or other API client using `openapi.yaml`: replace the server URL with the deployed Worker URL and configure HTTP Bearer authentication with the same bridge secret. The API client can enqueue `check_status`, `submit_training`, and `get_logs`. ACE polls on its Android scheduled network job and returns results. Android may defer periodic jobs; keep ACE's battery/background execution unrestricted for timely polling.

## Security

- All endpoints require the bearer secret; never commit it or put it in the APK source.
- The Cloudflare account API token is not used by runtime requests and must not be entered as the bridge bearer secret.
- The relay never exposes Kaggle, HF, or Supabase credentials.
- Only three fixed ACE actions are accepted. There is no arbitrary shell, file read, source edit, credential read, or code execution endpoint.
- Treat the bridge token as a password. Rotate the Worker secret and ACE vault value together if exposed.

## Protocol

- `GET /v1/health` — authenticated health check.
- `POST /v1/commands` — queue an allow-listed command.
- `GET /v1/commands/next?device=<id>` — ACE claims pending commands.
- `POST /v1/commands/{id}/result` — ACE posts execution result.
- `GET /v1/commands` — remote client reads recent command state/results.

This source is ready to deploy, but adding it to GitHub does not deploy it into the user's Cloudflare account or automatically register a ChatGPT Action. Those external account steps are required before remote access becomes live.

## Supabase training telemetry
The Worker also proxies Supabase job/event reads and accepts ACE-originated telemetry. See [SETUP.md](SETUP.md) for the complete deployment sequence, Worker secrets, Supabase schema, and Kaggle Secrets.

Configure Worker secrets `ACE_KAGGLE_INGEST_TOKEN`, `SUPABASE_URL`, and `SUPABASE_SERVICE_ROLE_KEY` in addition to `ACE_BRIDGE_TOKEN`. Do not put the Supabase service-role key in the Android app. Kaggle must have `ACE_JOB_TOKEN` matching the Worker ingest token and, when needed, `HF_TOKEN` for private datasets.

ACE now synchronises jobs/events from the Worker into its local SQLite database using the **SYNC TRAINING DATA FROM SUPABASE** action.
