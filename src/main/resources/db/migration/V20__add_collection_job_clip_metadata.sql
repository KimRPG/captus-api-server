alter table collection_job_clips
    add column summary text,
    add column edit_s3_uri varchar(2000);
