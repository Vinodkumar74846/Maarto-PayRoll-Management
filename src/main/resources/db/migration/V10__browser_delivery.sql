create table browser_push_key (
  id integer primary key check (id=1),
  public_key varchar(160),
  salt varchar(64),
  protected_key varchar(512)
);
insert into browser_push_key(id) values(1);
alter table push_delivery add column browser_device bigint references push_subscriptions(id) on delete set null;
create unique index delivery_browser_once on push_delivery(occurrence,browser_device);
