create table collection_jobs (
    id uuid primary key,
    type varchar(50) not null,
    platform varchar(50) not null,
    target_id varchar(255) not null,
    target_url varchar(2000) not null,
    status varchar(50) not null,
    deduplication_key varchar(512),
    analysis_job_id uuid,
    process_id bigint,
    exit_code int,
    started_at timestamp with time zone,
    finished_at timestamp with time zone,
    error_message text,
    created_at timestamp with time zone not null default current_timestamp,
    updated_at timestamp with time zone not null default current_timestamp,
    constraint uk_collection_jobs_deduplication_key unique (deduplication_key),
    constraint fk_collection_jobs_analysis_job
        foreign key (analysis_job_id) references chat_analysis_jobs (id),
    constraint ck_collection_jobs_type check (type in ('LIVE', 'VOD')),
    constraint ck_collection_jobs_platform check (platform in ('CHZZK', 'SOOP')),
    constraint ck_collection_jobs_status
        check (status in ('QUEUED', 'COLLECTING', 'ANALYZING', 'SUCCESS', 'FAILED'))
);

create index idx_collection_jobs_type_status_created
    on collection_jobs (type, status, created_at);
