create index idx_chat_raw_files_archive_overlap
    on chat_raw_files (
        kafka_topic,
        kafka_partition,
        analysis_job_id,
        end_kafka_offset,
        start_kafka_offset
    );
