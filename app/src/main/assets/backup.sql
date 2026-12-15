create table if not exists scripts (id uuid primary key, name text, content text, sha256 text, author text, created_at timestamptz);
create table if not exists runs (id uuid primary key, script_id uuid, status text, datasets jsonb, config jsonb, kernel text, requested_by text, created_at timestamptz, updated_at timestamptz);
create table if not exists events (id bigint primary key, run_id uuid, event_key text unique, type text, payload jsonb, source text, created_at timestamptz);
alter table scripts enable row level security;
alter table runs enable row level security;
alter table events enable row level security;
