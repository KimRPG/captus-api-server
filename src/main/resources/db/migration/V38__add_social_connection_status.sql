alter table social_connections
    add column status varchar(30) not null default 'ACTIVE',
    add column status_changed_at timestamptz not null default current_timestamp,
    add column last_verified_at timestamptz,
    add constraint ck_social_connections_status check (status in ('ACTIVE', 'REAUTH_REQUIRED'));
