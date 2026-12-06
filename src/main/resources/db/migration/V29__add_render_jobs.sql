create table render_jobs (
    id uuid primary key,
    user_id bigint not null references users (id) on delete cascade,
    collection_job_clip_id uuid not null references collection_job_clips (id) on delete cascade,
    input_hash varchar(64) not null,
    status varchar(32) not null,
    progress double precision not null default 0,
    stage varchar(20) not null,
    message varchar(500),
    region varchar(50) not null,
    function_name varchar(200) not null,
    bucket_name varchar(63) not null,
    render_id varchar(200),
    out_key varchar(1000),
    version bigint not null default 0,
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null,
    last_checked_at timestamp with time zone not null,
    completed_at timestamp with time zone,
    constraint ck_render_jobs_status check (status in
        ('STARTING', 'RENDERING', 'SUBMISSION_UNKNOWN', 'SUCCEEDED', 'FAILED')),
    constraint ck_render_jobs_progress check (progress >= 0 and progress <= 1),
    constraint ck_render_jobs_output check (status <> 'SUCCEEDED' or
        (render_id is not null and out_key is not null))
);

create table render_job_documents (
    job_id uuid primary key references render_jobs (id) on delete cascade,
    document jsonb not null,
    constraint ck_render_job_documents_object check (jsonb_typeof(document) = 'object')
);

create unique index uk_render_jobs_active_user on render_jobs (user_id)
    where status in ('STARTING', 'RENDERING', 'SUBMISSION_UNKNOWN');
create index idx_render_jobs_user_clip_created
    on render_jobs (user_id, collection_job_clip_id, created_at desc, id desc);
create index idx_render_jobs_pending_checked on render_jobs (last_checked_at)
    where status in ('STARTING', 'RENDERING', 'SUBMISSION_UNKNOWN');
