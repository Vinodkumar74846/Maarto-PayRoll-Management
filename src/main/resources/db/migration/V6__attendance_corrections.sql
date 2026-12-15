alter table payroll_archive add column original_monthly_id bigint;
update payroll_archive set original_monthly_id = monthly_id;
alter table payroll_archive alter column original_monthly_id set not null;
alter table payroll_archive alter column monthly_id drop not null;
