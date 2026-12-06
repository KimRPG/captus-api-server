-- Keep disconnected or mismatched monitors stopped when removing the old verification link.
update channel_monitors m
set enabled = false, lease_token = null, lease_expires_at = null
where not exists (
    select 1 from channel_ownerships o
    join oauth_accounts a on a.id = o.oauth_account_id
    join channels c on c.id = o.channel_id
    where o.id = m.ownership_id and o.channel_id = m.channel_id
      and a.user_id = m.user_id and a.provider = c.platform
      and a.provider_id = c.platform_channel_id
);

alter table channel_monitors drop column ownership_id;
drop table channel_ownerships;
