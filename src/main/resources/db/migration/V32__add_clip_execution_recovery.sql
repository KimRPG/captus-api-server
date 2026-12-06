alter table collection_job_executions drop constraint ck_collection_job_executions_status;
alter table collection_job_executions add constraint ck_collection_job_executions_status
    check (status in ('RUNNING', 'SUCCEEDED', 'FAILED', 'EXPIRED'));

alter table collection_jobs add column execution_attempts integer not null default 0;
update collection_jobs set execution_attempts = (
    select count(*) from collection_job_executions execution
    where execution.collection_job_id = collection_jobs.id
);
alter table collection_jobs add column dispatch_reservation_id uuid;
alter table collection_jobs add column next_dispatch_at timestamp with time zone;

alter table collection_job_event_inbox add column attempt_id uuid;
