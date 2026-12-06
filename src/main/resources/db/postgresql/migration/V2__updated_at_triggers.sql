create or replace function set_updated_at()
returns trigger as $$
begin
    new.updated_at = current_timestamp;
    return new;
end;
$$ language plpgsql;

create trigger trg_users_updated_at
before update on users
for each row execute function set_updated_at();

create trigger trg_oauth_accounts_updated_at
before update on oauth_accounts
for each row execute function set_updated_at();

create trigger trg_channels_updated_at
before update on channels
for each row execute function set_updated_at();

create trigger trg_streams_updated_at
before update on streams
for each row execute function set_updated_at();

create trigger trg_chat_raw_files_updated_at
before update on chat_raw_files
for each row execute function set_updated_at();

create trigger trg_chat_metric_buckets_updated_at
before update on chat_metric_buckets
for each row execute function set_updated_at();

create trigger trg_clip_candidates_updated_at
before update on clip_candidates
for each row execute function set_updated_at();

create trigger trg_transcriptions_updated_at
before update on transcriptions
for each row execute function set_updated_at();

create trigger trg_analysis_results_updated_at
before update on analysis_results
for each row execute function set_updated_at();

create trigger trg_short_form_videos_updated_at
before update on short_form_videos
for each row execute function set_updated_at();

create trigger trg_processing_jobs_updated_at
before update on processing_jobs
for each row execute function set_updated_at();
