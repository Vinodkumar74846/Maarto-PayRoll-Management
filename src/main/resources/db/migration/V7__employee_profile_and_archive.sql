alter table employees add column date_of_birth date;
alter table employees add column area varchar(120) not null default '';
alter table employees add column city varchar(120) not null default '';
alter table employees add column pincode varchar(20) not null default '';
alter table employees add column state varchar(120) not null default '';
alter table employees add column deleted_at timestamp with time zone;
alter table employees add column enabled_before_deletion boolean not null default true;

create index employees_deleted_at on employees(deleted_at);
