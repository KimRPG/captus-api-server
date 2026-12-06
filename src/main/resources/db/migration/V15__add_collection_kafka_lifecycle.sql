alter table collection_jobs add column job_kind varchar(50) not null default 'CHAT';
alter table collection_jobs add column request_event_id uuid;
alter table collection_jobs add column request_published_at timestamp with time zone;
alter table collection_jobs add column last_event_at timestamp with time zone;
alter table collection_jobs add column dispatch_attempts int not null default 0;
alter table collection_jobs add column progress_stage varchar(50);
alter table collection_jobs add column progress_done int;
alter table collection_jobs add column progress_total int;
alter table collection_jobs add column error_code varchar(100);

update collection_jobs
set deduplication_key = 'CHAT:' || deduplication_key
where deduplication_key is not null;

alter table collection_jobs drop constraint ck_collection_jobs_status;
alter table collection_jobs
    add constraint ck_collection_jobs_status
        check (status in ('QUEUED', 'ACCEPTED', 'COLLECTING', 'ANALYZING', 'SUCCESS', 'FAILED'));

alter table collection_jobs
    add constraint ck_collection_jobs_job_kind check (job_kind in ('CHAT', 'CLIP'));

alter table collection_jobs
    add constraint ck_collection_jobs_progress_stage
        check (progress_stage is null or progress_stage in ('COLLECTING', 'PROCESSING'));
