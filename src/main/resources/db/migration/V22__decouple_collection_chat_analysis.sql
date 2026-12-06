alter table collection_jobs
    add column chat_analysis_completed_at timestamp with time zone;

update collection_jobs
set chat_analysis_completed_at = coalesce(
    (
        select chat_analysis_jobs.finished_at
        from chat_analysis_jobs
        where chat_analysis_jobs.id = collection_jobs.analysis_job_id
    ),
    updated_at
)
where analysis_job_id in (
    select id
    from chat_analysis_jobs
    where status = 'SUCCESS'
);
