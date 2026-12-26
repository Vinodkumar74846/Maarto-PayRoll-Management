alter table push_delivery add column failure_reason varchar(180);
alter table push_subscriptions add column last_test_ms bigint;
