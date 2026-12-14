# ACE — AI Compute Engine

ACE is an Android control app for importing a training workload and submitting it to Kaggle. Kaggle executes the workload; ACE does not train models on the phone. ACE does not bundle or author a default training script: import your own `training.py`, which is submitted unchanged.

## App workflow

1. Save Kaggle username/API token in the encrypted Credential Vault. Optional Hugging Face repository/token, Supabase URL/key and Cloudflare bridge token are also supported.
2. Import your own `.py` file; ACE stores it in app-private storage as `training.py`.
3. Optionally attach Kaggle dataset identifiers (`owner/dataset`) or upload curated data as a private Kaggle dataset.
4. Submit to Kaggle CPU. The imported source is sent unchanged, internet access is enabled and GPU is disabled.
5. Check Kaggle job status, retrieve Supabase logs, and download the configured Hugging Face artifact.

## Data-source catalogue

The app includes discovery references for Hugging Face Datasets, Common Corpus, Project Gutenberg, Standard Ebooks/Wikisource, Wikimedia dumps/Commons, OpenAlex, PubMed Central, arXiv, Mozilla Common Voice, LibriVox, Freesound, NASA/NOAA, GBIF, OpenStreetMap, GitHub, Zenodo and Common Crawl. These are discovery references, not automatic dataset downloads. Kaggle can attach Kaggle dataset IDs directly. Other sources must be fetched by the imported training.py itself; ACE does not rewrite it or inject downloader code. Check the licence and reuse conditions for each dataset or work.

## Preserved integrations

- Kaggle: private kernel submission, CPU-only configuration, Kaggle dataset attachments and status retrieval.
- Hugging Face: encrypted repository/token fields and resumable artifact download.
- Supabase: optional REST log retrieval from `/rest/v1/logs` using `id`, `run` and `msg`.
- Vault: AES-GCM encryption with Android Keystore; device screen-lock gate.

## Build and signing

The complete Android source is committed directly in this repository: Gradle configuration, manifest, Java application classes, app icon/theme resources and Supabase integration notes. GitHub Actions builds an APK on pushes to `main`.

Configure these Actions secrets for a production-signed APK: `ACE_KEYSTORE_BASE64`, `ACE_STORE_PASSWORD`, `ACE_KEY_ALIAS`, and `ACE_KEY_PASSWORD`. Without them, CI builds an installable debug preview, not a production release.

ACE is infrastructure, not the NOESIS cognitive architecture. A successful Android build does not prove live Kaggle, Hugging Face write, or Supabase operations; those require real credentials and integration tests.

## App-managed remote source URLs

The Data Sources panel accepts direct HTTPS file or API download URLs, one per line. These URLs are saved in ACE separately from the imported `training.py`. On Submit, ACE creates a transient Kaggle execution wrapper containing the untouched imported source plus a source manifest. Kaggle downloads each URL to `/kaggle/working/ace_sources` before executing the user's file. The wrapper exposes:
- `ACE_DATA_ROOT`: local directory containing fetched source files
- `ACE_DATA_MANIFEST`: JSON manifest with source URL, saved path and response metadata
- `ACE_SOURCE_FILES`: JSON list of downloaded file paths

The imported `training.py` is not edited or replaced in ACE storage. It runs after acquisition in the same Python process. The training file must consume the supplied directory/manifest if it needs the downloaded material; ACE cannot infer a model's data schema. Use direct downloadable file/API endpoints, not general website homepages. HTTPS is required. Kaggle internet access must be enabled for remote acquisition to work; Kaggle's public API behaviour and account settings can constrain this. If Kaggle runs with internet disabled, external URL acquisition will fail. Kaggle's API kernel metadata natively supports Kaggle dataset slugs, not arbitrary URL data-source entries; ACE therefore uses a pre-execution fetch adapter rather than pretending URLs are Kaggle dataset IDs.


## Credential handling

Kaggle, Hugging Face, Supabase and Cloudflare credential values are stored locally using Android Keystore-backed AES-GCM encryption. Cloudflare credentials remain on the ACE side; they are not included in the Kaggle job payload. Kaggle's documented Secrets interface is managed through the Kaggle website and is not exposed by the public CLI, so ACE does not silently copy HF or Supabase secrets into notebook source. Configure Kaggle Secrets separately for workloads that require private HF/Supabase access until a secure broker integration is deployed.
