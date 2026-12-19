package maarto;

import static java.math.BigDecimal.ZERO;
import static maarto.Check.*;

import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.*;
import java.util.function.Function;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

record Query(String period, String q, String state, String sort, Integer page, Integer size, String employeeCode) {}

record PageView<T>(List<T> items, long total) {}

record EmployeeOption(long id, String code, String person, boolean enabled, boolean applicable) {}

record EmployeeMonth(String period, Attendance attendance, Result payroll) {}

record EmployeeOverview(Profile profile, List<EmployeeMonth> months) {}

@Service
@Transactional(readOnly = true)
class DirectoryService {

  private final EntityManager db;
  private final Ledger ledger;

  DirectoryService(EntityManager db, Ledger ledger) {
    this.db = db;
    this.ledger = ledger;
  }

  PageView<Profile> employees(Query q) {
    return employees(q, false);
  }

  PageView<Profile> employees(Query q, boolean export) {
    return search(q, Employee.class, "Employee e", "e", false, false, export, Mapper::profile);
  }

  List<EmployeeOption> employeeOptions() {
    return db.createQuery(
      "select new maarto.EmployeeOption(e.id, e.code, e.person, e.account.enabled, e.salary.applicable) from Employee e " +
        "where e.deletedAt is null order by e.code",
      EmployeeOption.class
    ).getResultList();
  }

  PageView<Attendance> attendance(Query q, boolean mine, boolean export) {
    return search(
      q,
      MonthEntry.class,
      "MonthEntry m join m.employee e join m.cycle c",
      "m",
      mine,
      false,
      export,
      Mapper::attendance
    );
  }

  PageView<Result> payroll(Query q, boolean mine, boolean approved, boolean export) {
    return search(
      q,
      Pay.class,
      "Pay p join p.monthly m join m.employee e join m.cycle c",
      "p",
      mine,
      approved,
      export,
      p -> new Result(p.id, p.version, p.state, ledger.decode(p.snapshot))
    );
  }

  EmployeeOverview employeeOverview(Profile profile) {
    YearMonth lastCompleteMonth = YearMonth.now().minusMonths(1);
    List<String> periods = List.of(
      lastCompleteMonth.minusMonths(2).toString(),
      lastCompleteMonth.minusMonths(1).toString(),
      lastCompleteMonth.toString()
    );
    var attendance = db
      .createQuery(
        "select m from MonthEntry m where m.employee.id=:employee and m.cycle.period in :periods",
        MonthEntry.class
      )
      .setParameter("employee", profile.id())
      .setParameter("periods", periods)
      .getResultList();
    var payroll = db
      .createQuery(
        "select p from Pay p where p.monthly.employee.id=:employee and p.monthly.cycle.period in :periods and p.state in ('PUBLISHED','PAID')",
        Pay.class
      )
      .setParameter("employee", profile.id())
      .setParameter("periods", periods)
      .getResultList();
    Map<String, Attendance> attendanceByMonth = new HashMap<>();
    for (var month : attendance) attendanceByMonth.put(month.cycle.period, Mapper.attendance(month));
    Map<String, Result> payrollByMonth = new HashMap<>();
    for (var pay : payroll) payrollByMonth.put(
      pay.monthly.cycle.period,
      new Result(pay.id, pay.version, pay.state, ledger.decode(pay.snapshot))
    );
    return new EmployeeOverview(
      profile,
      periods
        .stream()
        .map(month -> new EmployeeMonth(month, attendanceByMonth.get(month), payrollByMonth.get(month)))
        .toList()
    );
  }

  // Only fixed JPQL fragments from this class enter the statement. User values are bound below.
  private <E, D> PageView<D> search(
    Query q,
    Class<E> type,
    String source,
    String alias,
    boolean mine,
    boolean approved,
    boolean export,
    Function<E, D> mapper
  ) {
    String from = " from " + source + " where 1=1";
    Map<String, Object> args = new HashMap<>();
    boolean staff = type.equals(Employee.class),
      pay = type.equals(Pay.class);
    if (mine) {
      from += " and e.account.id=:owner";
      args.put("owner", current());
      if (pay) from += " and p.state in ('PUBLISHED','PAID')";
    } else if (approved) from += " and p.state<>'DRAFT'";
    if (!staff && q.period() != null && !q.period().isBlank()) {
      from += " and c.period=:period";
      args.put("period", period(q.period()).toString());
    }
    if (q.employeeCode() != null && !q.employeeCode().isBlank()) {
      from += " and e.code=:employeeCode";
      args.put("employeeCode", q.employeeCode());
    }
    if (q.q() != null && !q.q().isBlank()) {
      from += " and (locate(:term,lower(e.code))>0 or locate(:term,lower(e.person))>0)";
      args.put("term", q.q().strip().toLowerCase(Locale.ROOT));
    }
    if (staff) {
      if ("DELETED".equals(q.state())) {
        from += " and e.deletedAt>:deletedCutoff";
        args.put("deletedCutoff", EmployeeRetention.cutoff());
      } else {
        from += " and e.deletedAt is null";
      }
    }
    if (q.state() != null && !q.state().isBlank()) {
      if (pay) {
        from += " and p.state=:state";
        args.put("state", q.state());
      }
      if (staff && !"DELETED".equals(q.state())) {
        require(Set.of("ACTIVE", "INACTIVE").contains(q.state()), "Invalid account status");
        from += " and e.account.enabled=:active";
        args.put("active", q.state().equals("ACTIVE"));
      }
    }
    String order = switch (Objects.toString(q.sort(), "")) {
      case "name" -> "e.person";
      case "code" -> "e.code";
      case "net" -> pay ? "p.net" : "e.code";
      default -> staff ? "e.code desc" : "c.period desc,e.code desc";
    };
    var count = db.createQuery("select count(" + alias + ")" + from, Long.class);
    var data = db.createQuery("select " + alias + from + " order by " + order + "," + alias + ".id", type);
    args.forEach((k, v) -> {
      count.setParameter(k, v);
      data.setParameter(k, v);
    });
    if (!export) {
      int limit = q.size() == null ? 25 : q.size(),
        index = q.page() == null ? 0 : q.page();
      require(
        limit > 0 && limit <= 500 && index >= 0 && (long) index * limit <= Integer.MAX_VALUE,
        "Invalid page or size"
      );
      data.setFirstResult(index * limit).setMaxResults(limit);
    }
    return new PageView<>(data.getResultList().stream().map(mapper).toList(), count.getSingleResult());
  }

  Map<String, Object> dashboard() {
    YearMonth lastMonth = YearMonth.now().minusMonths(1);
    BigDecimal paidLastMonth = db
      .createQuery(
        "select sum(p.net) from Pay p where p.monthly.cycle.period=:month and p.state='PAID'",
        BigDecimal.class
      )
      .setParameter("month", lastMonth.toString())
      .getSingleResult();
    return Map.of(
      "totalEmployees",
      db.createQuery("select count(e) from Employee e where e.deletedAt is null", Long.class).getSingleResult(),
      "salaryPaidLastMonth",
      Objects.requireNonNullElse(paidLastMonth, ZERO),
      "lastPaidMonth",
      lastMonth.toString()
    );
  }
}
