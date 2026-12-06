create table user_style_templates (
    id uuid primary key,
    user_id bigint not null references users (id) on delete cascade,
    template_id varchar(64) not null,
    version integer not null check (version >= 1),
    template jsonb not null,
    created_at timestamp with time zone not null default current_timestamp,
    updated_at timestamp with time zone not null default current_timestamp,
    constraint uk_user_style_templates_user_template unique (user_id, template_id),
    constraint ck_user_style_templates_template check (jsonb_typeof(template) = 'object')
);
