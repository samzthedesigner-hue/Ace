-- ACE training telemetry. Only the Cloudflare Worker service-role credential may write/read these tables.
create table if not exists public.ace_training_jobs (
 run text primary key,
 status text not null default 'queued',
 details jsonb not null default '{}'::jsonb,
 created_at timestamptz not null default now(),
 updated_at timestamptz not null default now()
);
create table if not exists public.ace_training_events (
 event_id uuid primary key,
 run text not null references public.ace_training_jobs(run) on delete cascade,
 event_type text not null,
 payload jsonb not null default '{}'::jsonb,
 source text not null default 'kaggle',
 created_at timestamptz not null default now()
);
create index if not exists ace_training_events_run_created_idx on public.ace_training_events(run,created_at,event_id);
create index if not exists ace_training_jobs_updated_idx on public.ace_training_jobs(updated_at desc);
alter table public.ace_training_jobs enable row level security;
alter table public.ace_training_events enable row level security;
revoke all on public.ace_training_jobs from anon,authenticated;
revoke all on public.ace_training_events from anon,authenticated;
grant all on public.ace_training_jobs to service_role;
grant all on public.ace_training_events to service_role;
