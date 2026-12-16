package maarto;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import static maarto.Check.require;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class EmployeeRetention {

  private final EntityManager db;

  private final Ledger ledger;

  EmployeeRetention(Ledger ledger) {
    this.ledger = ledger;
    this.db = ledger.db();
  }

  static Instant cutoff() {
    return Instant.now().atZone(ZoneOffset.UTC).minusMonths(3).toInstant();
  }

  @Scheduled(cron = "0 0 * * * *")
  @Transactional
  public void purgeExpired() {
    List<Long> expired = db
      .createQuery("select e.id from Employee e where e.deletedAt <= :cutoff", Long.class)
      .setParameter("cutoff", cutoff())
      .getResultList();
    for (long id : expired) {
      var employee = db.find(Employee.class, id, LockModeType.PESSIMISTIC_WRITE);
      if (employee != null && employee.deletedAt != null && !employee.deletedAt.isAfter(cutoff())) purge(id);
    }
  }

  @Transactional
  public void deleteConfirmed(long id, long version, String confirmCode) {
    var employee = db.find(Employee.class, id, LockModeType.PESSIMISTIC_WRITE);
    require(employee != null && employee.deletedAt != null, "Only employees in deleted history can be removed permanently.");
    require(employee.version == version, "Refresh the employee list and review this record.");
    require(employee.code.equals(confirmCode), "Enter the exact employee ID to confirm.");
    purge(id);
    ledger.log("Permanently deleted employee " + id);
  }

  private void purge(long employeeId) {
    List<Long> accounts = db
      .createQuery("select e.account.id from Employee e where e.id=:employeeId", Long.class)
      .setParameter("employeeId", employeeId)
      .getResultList();
    if (accounts.isEmpty()) return;
    long accountId = accounts.getFirst();
    delete(
      "delete from support_messages where ticket_id in (select id from support_tickets where employee_id=:employeeId) " +
        "or author_id in (select account_id from employees where id=:employeeId)",
      employeeId
    );
    delete("delete from admin_announcement_recipients where employee_id=:employeeId", employeeId);
    db.createNativeQuery(
      "delete from admin_announcements where not exists " +
        "(select 1 from admin_announcement_recipients r where r.announcement_id=admin_announcements.id)"
    ).executeUpdate();
    delete("delete from support_tickets where employee_id=:employeeId", employeeId);
    delete(
      "delete from push_subscriptions where account_id in (select account_id from employees where id=:employeeId)",
      employeeId
    );
    delete(
      "delete from refresh_tokens where account_id in (select account_id from employees where id=:employeeId)",
      employeeId
    );
    delete(
      "delete from attendance_records where monthly_id in (select id from monthly_attendance where employee_id=:employeeId)",
      employeeId
    );
    delete(
      "delete from payroll_earnings where pay_id in (select p.id from payroll_records p join monthly_attendance m on m.id=p.monthly_id where m.employee_id=:employeeId)",
      employeeId
    );
    delete(
      "delete from payroll_deductions where pay_id in (select p.id from payroll_records p join monthly_attendance m on m.id=p.monthly_id where m.employee_id=:employeeId)",
      employeeId
    );
    delete(
      "delete from payslips where pay_id in (select p.id from payroll_records p join monthly_attendance m on m.id=p.monthly_id where m.employee_id=:employeeId)",
      employeeId
    );
    delete(
      "delete from payroll_archive where original_monthly_id in (select id from monthly_attendance where employee_id=:employeeId) " +
        "or monthly_id in (select id from monthly_attendance where employee_id=:employeeId)",
      employeeId
    );
    delete(
      "delete from payroll_records where monthly_id in (select id from monthly_attendance where employee_id=:employeeId)",
      employeeId
    );
    delete("delete from monthly_attendance where employee_id=:employeeId", employeeId);
    delete("delete from salary_revision_history where employee_id=:employeeId", employeeId);
    delete("delete from bank_details where employee_id=:employeeId", employeeId);
    delete("delete from salary_structures where employee_id=:employeeId", employeeId);
    delete("delete from employees where id=:employeeId", employeeId);
    db.createNativeQuery("delete from users where id=:accountId").setParameter("accountId", accountId).executeUpdate();
  }

  private void delete(String sql, long employeeId) {
    db.createNativeQuery(sql).setParameter("employeeId", employeeId).executeUpdate();
  }
}
