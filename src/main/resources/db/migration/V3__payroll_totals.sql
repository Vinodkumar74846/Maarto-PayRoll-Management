alter table payroll_records add column gross numeric(18,2);
alter table payroll_records add column net numeric(18,2);
update payroll_records set gross = (select sum(amount) from payroll_earnings where pay_id=payroll_records.id);
update payroll_records set net = gross - (select sum(amount) from payroll_deductions where pay_id=payroll_records.id);
alter table payroll_records alter column gross set not null;
alter table payroll_records alter column net set not null;
create index payroll_state on payroll_records(state,monthly_id);
