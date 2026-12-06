create table collection_job_executions (
    attempt_id uuid primary key,
    collection_job_id uuid not null references collection_jobs (id) on delete cascade,
    claim_request_id uuid not null,
    worker_id varchar(200) not null,
    status varchar(20) not null,
    lease_expires_at timestamp with time zone not null,
    last_heartbeat_at timestamp with time zone not null,
    started_at timestamp with time zone not null,
    finished_at timestamp with time zone,
    constraint uk_collection_job_executions_claim unique (collection_job_id, claim_request_id),
    constraint ck_collection_job_executions_status check (status in ('RUNNING', 'EXPIRED'))
);

alter table collection_jobs add column current_attempt_id uuid;
create index idx_collection_job_executions_lease
    on collection_job_executions (status, lease_expires_at);
