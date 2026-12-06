alter table channels drop constraint fk_channels_user;
drop index idx_channels_user_id;
alter table channels drop column user_id;

alter table streams
    add constraint uk_streams_channel_platform_stream_id
        unique (channel_id, platform_stream_id);
