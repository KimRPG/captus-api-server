alter table chat_metric_buckets
    add column subscription_count int not null default 0;

alter table chat_analysis_summaries
    add column total_subscription_count bigint not null default 0;
