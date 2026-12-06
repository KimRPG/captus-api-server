create table collection_job_requesters (
    collection_job_id uuid not null,
    user_id bigint not null,
    requested_at timestamp with time zone not null default current_timestamp,
    primary key (collection_job_id, user_id),
    constraint fk_collection_job_requesters_job
        foreign key (collection_job_id) references collection_jobs (id) on delete cascade,
    constraint fk_collection_job_requesters_user
        foreign key (user_id) references users (id) on delete cascade
);
