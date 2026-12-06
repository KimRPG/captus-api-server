update collection_jobs
set request_event_id = gen_random_uuid()
where type = 'VOD'
  and status in ('QUEUED', 'ACCEPTED', 'COLLECTING', 'ANALYZING')
  and request_event_id is null;
