# ACE — AI Compute Engine

ACE is an Android control app for importing a training workload and submitting it to Kaggle. Kaggle executes the workload; ACE does not train models on the phone. ACE does not bundle or author a default training script: import your own `training.py`, which is submitted unchanged.

## App workflow

1. Save Kaggle username/API token in the encrypted Credential Vault. Optional Hugging Face repository/token and Supabase URL/key are also supported.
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
