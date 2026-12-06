alter table collection_job_clips
    add column edit_document_version integer,
    add column edit_project_status varchar(20) not null default 'PENDING',
    add column edit_project_checked_at timestamp with time zone,
    add constraint ck_collection_job_clips_edit_document_version
        check (edit_document_version in (1, 2)),
    add constraint ck_collection_job_clips_edit_project_status
        check (edit_project_status in ('PENDING', 'READY', 'FAILED'));

create index idx_collection_job_clips_edit_project_preparation
    on collection_job_clips (edit_project_checked_at, created_at, id)
    where edit_s3_uri is not null and edit_project_status <> 'READY';

create table collection_job_clip_projects_v2 (
    id uuid primary key,
    collection_job_clip_id uuid not null references collection_job_clips (id) on delete cascade,
    source_s3_uri varchar(2000) not null,
    edit_document jsonb not null,
    created_at timestamp with time zone not null default current_timestamp,
    updated_at timestamp with time zone not null default current_timestamp,
    constraint uk_collection_job_clip_projects_v2_clip unique (collection_job_clip_id),
    constraint ck_collection_job_clip_projects_v2_document
        check (jsonb_typeof(edit_document) = 'object')
);

create table collection_job_clip_edits_v2 (
    id uuid primary key,
    collection_job_clip_id uuid not null references collection_job_clips (id) on delete cascade,
    user_id bigint not null references users (id) on delete cascade,
    source_s3_uri varchar(2000),
    edit_document jsonb,
    revision bigint not null default 0 check (revision >= 0),
    created_at timestamp with time zone not null default current_timestamp,
    updated_at timestamp with time zone not null default current_timestamp,
    constraint uk_collection_job_clip_edits_v2_clip_user unique (collection_job_clip_id, user_id),
    constraint ck_collection_job_clip_edits_v2_document
        check (jsonb_typeof(edit_document) = 'object'),
    constraint ck_collection_job_clip_edits_v2_source
        check (edit_document is null or source_s3_uri is not null)
);

create index idx_collection_job_clip_edits_v2_user on collection_job_clip_edits_v2 (user_id);
