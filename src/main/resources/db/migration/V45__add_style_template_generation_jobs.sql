create table style_template_generation_jobs (
    id uuid primary key,
    user_id bigint not null references users (id) on delete cascade,
    status varchar(16) not null check (status in ('QUEUED', 'RUNNING', 'COMPLETED', 'FAILED')),
    image_bytes bytea,
    image_mime_type varchar(32) not null,
    image_width integer not null,
    image_height integer not null,
    template jsonb,
    error_code varchar(100),
    deadline_at timestamp with time zone not null,
    expires_at timestamp with time zone not null,
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null,
    constraint ck_style_template_generation_image_size check (octet_length(image_bytes) <= 31457280)
);

create unique index uk_style_template_generation_active_user
    on style_template_generation_jobs (user_id) where status in ('QUEUED', 'RUNNING');
create index idx_style_template_generation_queue
    on style_template_generation_jobs (created_at) where status = 'QUEUED';
create index idx_style_template_generation_deadline
    on style_template_generation_jobs (deadline_at) where status in ('QUEUED', 'RUNNING');
create index idx_style_template_generation_expiration on style_template_generation_jobs (expires_at);
