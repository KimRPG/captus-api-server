alter table oauth_accounts
    drop constraint fk_oauth_accounts_user;

alter table oauth_accounts
    add constraint fk_oauth_accounts_user
        foreign key (user_id) references users (id) on delete cascade;
