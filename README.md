# ACE — AI Compute Engine

ACE is an Android control app for importing a training workload and submitting it to Kaggle. Kaggle executes the workload; ACE does not train models on the phone. ACE does not bundle or author a default training script: import your own `training.py`.

## App workflow

1. Save Kaggle username/API token in the encrypted Credential Vault. Optional Hugging Face repository/token, Supabase URL/key and Cloudflare bridge token are also supported.
2. Import your own `.py` file; ACE stores it in app-private storage as `training.py`.
3. Optionally attach Kaggle dataset identifiers (`owner/dataset`) or upload curated data as a private Kaggle dataset.
4. Submit to Kaggle CPU. The imported source is submitted through ACE's Kaggle execution adapter; GPU is disabled.
5. Check Kaggle job status, retrieve Supabase logs, and download the configured Hugging Face artifact.

## Download the Android app

Every successful build from `main` publishes a GitHub Release containing a directly downloadable **`ACE.apk`** asset. Download the APK asset from the repository's Releases page and install it on Android; it is not necessary to download the source repository or a ZIP archive.

The release workflow builds the Android `release` variant. If all four production signing secrets are configured — `ACE_KEYSTORE_BASE64`, `ACE_STORE_PASSWORD`, `ACE_KEY_ALIAS`, and `ACE_KEY_PASSWORD` — the APK is signed with that stable production key. Without them, CI signs the release variant with its temporary runner debug key so the APK is installable as a preview. Such preview builds are not upgrade-compatible guarantees across separate CI runs. Configure a stable production keystore before distributing upgradeable production releases.

## Data-source catalogue

The app currently contains discovery references for Hugging Face Datasets, Common Corpus, Project Gutenberg, Standard Ebooks/Wikisource, Wikimedia dumps/Commons, OpenAlex, PubMed Central, arXiv, Mozilla Common Voice, LibriVox, Freesound, NASA/NOAA, GBIF, OpenStreetMap, GitHub, Zenodo and Common Crawl. These references are not yet a complete searchable Hugging Face catalogue or automatic all-domain dataset acquisition system. Kaggle can attach Kaggle dataset IDs directly. Other sources require working acquisition logic and accessible endpoints. Check the licence and reuse conditions for each dataset or work.

## Preserved integrations

- Kaggle: private kernel submission, CPU-only configuration, Kaggle dataset attachments and status retrieval.
- Hugging Face: encrypted repository/token fields and resumable artifact download.
- Supabase: optional REST log retrieval from `/rest/v1/logs` using `id`, `run` and `msg`.
- Vault: AES-GCM encryption with Android Keystore; device screen-lock gate.

## App-managed remote source URLs

The Data Sources panel accepts direct HTTPS file or API download URLs, one per line. These URLs are saved in ACE separately from the imported `training.py`. On Submit, ACE creates a transient Kaggle execution wrapper containing the imported source plus a source manifest. Kaggle downloads each URL to `/kaggle/working/ace_sources` before executing the user's file. The wrapper exposes:

- `ACE_DATA_ROOT`: local directory containing fetched source files
- `ACE_DATA_MANIFEST`: JSON manifest with source URL, saved path and response metadata
- `ACE_SOURCE_FILES`: JSON list of downloaded file paths

The training file must consume the supplied directory/manifest if it needs the downloaded material; ACE cannot infer a model's data schema. Use direct downloadable file/API endpoints, not general website homepages. Kaggle internet access must be enabled for remote acquisition. The native Kaggle dataset attachment field accepts Kaggle dataset slugs; arbitrary URLs are acquired separately by ACE's pre-execution adapter.

## Credential handling

Kaggle, Hugging Face, Supabase and Cloudflare credential values are stored locally using Android Keystore-backed AES-GCM encryption. Cloudflare credentials remain on the ACE side; they are not included in the Kaggle job payload. Kaggle's Secrets interface is managed through Kaggle's website; ACE does not silently copy HF or Supabase secrets into notebook source. Configure Kaggle Secrets separately for workloads that require private HF/Supabase access until a secure broker integration is deployed.

## Current implementation boundaries

The APK build and release pipeline is separate from proof of live service integration. A successful build does not prove Kaggle execution, full Hugging Face dataset discovery/acquisition, Cloudflare bridge operation or Supabase write integration; those require dedicated implementation and live tests.


## Cloudflare remote-control bridge

ACE includes a Cloudflare Worker + Durable Object command relay under `cloudflare/`. The Worker is the remote backend boundary between an authorised assistant/API client and the ACE Android app. External clients enqueue an allow-listed command; ACE polls the Worker, executes the requested local ACE operation, and posts a result. The bridge never returns Kaggle, Hugging Face, Supabase, or Cloudflare credentials.

Supported command actions:
- `check_status`: query the currently configured Kaggle kernel status.
- `submit_training`: submit the imported training.py through the existing ACE Kaggle path.
- `get_logs`: fetch ACE's current job/log view.

ACE also checks the bridge when the existing Android periodic network job runs (Android may defer this background schedule); the Connections panel has manual test and poll controls. Configure the Worker's `ACE_BRIDGE_TOKEN` secret and enter the deployed Worker URL plus the same bridge token in ACE's encrypted Vault. The Cloudflare account API token is not the runtime bridge credential and is never sent with bridge requests.

Deployment instructions and the OpenAPI contract for an authorised ChatGPT Action/API client are in `cloudflare/README.md` and `cloudflare/openapi.yaml`. This repository change does not deploy a Worker into your Cloudflare account or register a ChatGPT Action: those require your Cloudflare account deployment and an Action/connector connection. Until those are completed, remote assistant access is not live.
