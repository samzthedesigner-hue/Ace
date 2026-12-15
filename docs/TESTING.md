# Verification checklist

Legend: TESTED = run against a local copy of the backend with a real run of the Kaggle bootstrap
(sqlite stands in for D1; Kaggle and Hugging Face calls were simulated). LIVE = needs your accounts.

1  Import a training.py                     LIVE  Notebook tab: paste or Import, star it
2  Discover datasets                        TESTED (search, domains, browse); LIVE against Hugging Face
3  Select datasets                          LIVE  Data tab
4  Submit a run                             TESTED (backend); LIVE (Kaggle accepts the push)
5  Kaggle receives the submission           LIVE  Runs tab shows queued, then running
6  Kaggle acquires the datasets             TESTED (url type); LIVE (hf, kaggle types)
7  Script executes unchanged                TESTED (sha256 checked, bytes identical)
8  Kaggle sends telemetry                   TESTED (log, metric, checkpoint, output events)
9  Backend stores telemetry                 TESTED (events read back from the database)
10 App retrieves records                    LIVE  Runs tab > Sync now
11 App stores in SQLite                     LIVE  turn on airplane mode: history stays
12 App shows history                        LIVE
13 Duplicates handled                       TESTED (repeated event key ignored)
14 Failure handling                         TESTED (dataset, training, auth, backend kinds)
15 Authorised remote commands               TESTED (agent scopes, approval, OAuth + PKCE, MCP)

First thing to do after install: Setup > "Self-test all connections".
Expect PASS for database, kaggle and huggingface (backup passes once configured).
