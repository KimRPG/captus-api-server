create table collection_job_event_inbox (
    event_id uuid primary key,
    collection_job_id uuid not null,
    event_type varchar(100) not null,
    processed_at timestamp with time zone not null,
    constraint fk_collection_job_event_inbox_job
        foreign key (collection_job_id) references collection_jobs (id) on delete cascade
);

create index idx_collection_job_event_inbox_job_id
    on collection_job_event_inbox (collection_job_id);
