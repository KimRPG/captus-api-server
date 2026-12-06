alter table oauth_accounts drop constraint ck_oauth_accounts_provider;

alter table oauth_accounts
    add constraint ck_oauth_accounts_provider
        check (provider in ('CHZZK', 'KAKAO', 'SOOP', 'GOOGLE'));
