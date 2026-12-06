create index idx_collection_job_requesters_user_requested_at
    on collection_job_requesters (
        user_id,
        requested_at desc,
        collection_job_id desc
    );
