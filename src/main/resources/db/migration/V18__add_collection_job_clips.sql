create table collection_job_clips (
    id uuid primary key,
    collection_job_id uuid not null,
    clip_id varchar(255) not null,
    spike_sec double precision not null,
    start_sec double precision not null,
    end_sec double precision not null,
    score int,
    s3_uri varchar(2000),
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null,
    constraint fk_collection_job_clips_job
        foreign key (collection_job_id) references collection_jobs (id) on delete cascade,
    constraint uk_collection_job_clips_job_clip unique (collection_job_id, clip_id),
    constraint ck_collection_job_clips_score
        check (score is null or score between 0 and 10)
);

create index idx_collection_job_clips_job_spike
    on collection_job_clips (collection_job_id, spike_sec);
