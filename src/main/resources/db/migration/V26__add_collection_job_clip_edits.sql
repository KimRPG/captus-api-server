create table collection_job_clip_edits (
    id uuid primary key,
    collection_job_clip_id uuid not null,
    user_id bigint not null,
    edit_document jsonb not null,
    revision bigint not null,
    created_at timestamp with time zone not null default current_timestamp,
    updated_at timestamp with time zone not null default current_timestamp,
    constraint fk_collection_job_clip_edits_clip
        foreign key (collection_job_clip_id)
            references collection_job_clips (id) on delete cascade,
    constraint fk_collection_job_clip_edits_user
        foreign key (user_id)
            references users (id) on delete cascade,
    constraint uk_collection_job_clip_edits_clip_user
        unique (collection_job_clip_id, user_id),
    constraint ck_collection_job_clip_edits_document
        check (jsonb_typeof(edit_document) = 'object'),
    constraint ck_collection_job_clip_edits_revision
        check (revision > 0)
);

create index idx_collection_job_clip_edits_user
    on collection_job_clip_edits (user_id);
