# Optional Supabase logging

The training scripts can post `{run, msg}` rows to `/rest/v1/logs`. This feature is optional and is not required for Kaggle CPU submission or status checks.

Create a table with columns:
- `id`: generated identity / primary key
- `run`: text, not null
- `msg`: text, not null

Then configure suitable private access policies and add Kaggle Notebook Secrets `SUPABASE_URL` and `SUPABASE_KEY`. Do not use a service-role key in a public client or commit credentials. The Android app's optional log reader uses the key stored in its local encrypted vault; keep the table access limited to your account.
