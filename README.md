# ACE

## Build the app (GitHub, from a phone browser)
1. Repo Settings > Secrets and variables > Actions: add SIGNING_PASSWORD (16+ characters).
2. Create .github/workflows/build.yml (paste the workflow) and upload ace.txt to the repo.
3. When the Actions run finishes, download:
   https://github.com/samzthedesigner-hue/Ace/releases/latest/download/ace.apk

## Set up the backend (inside the app)
Setup tab, fill the Vault, tap "Set up backend":
- Cloudflare API token (needs: Workers Scripts Edit, D1 Edit, Account Settings Read)
- Kaggle username + Kaggle API token
- Hugging Face token
- Optional backup: Supabase access token (and project ref if you have several projects)
The app creates the database, uploads the Worker, stores your tokens as Worker secrets
and saves the backend address and a private ACE key in the Vault.

## Notebook
Notebook tab: paste or import files, mark the entry file with the star, choose
CPU / T4 / P100, press Run. The entry file is sent unchanged; other files are placed beside it.
Datasets are listed in the JSON file named by the ACE_MANIFEST environment variable.
Each Run is its own Kaggle job, so a CPU notebook and a GPU notebook can run together.

## Docs
docs/API.md describes every endpoint and operation. docs/TESTING.md lists the 15 checks.

## Connect an AI (Claude, ChatGPT, others)
Setup tab > "Allow an AI to connect" gives a one-time code and the address
<backend>/mcp. Add it as a custom connector; on the sign-in page enter the code.
Revoke any time under "Connected agents". AI training requests wait for your approval in Runs.
