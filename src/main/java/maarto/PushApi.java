package maarto;

import static maarto.Check.require;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
class PushApi {

  final JdbcTemplate db;
  final FirebaseDelivery firebase;
  final PushNotifications browser;
  final ZoneId zone;

  PushApi(
    JdbcTemplate db,
    FirebaseDelivery firebase,
    PushNotifications browser,
    @org.springframework.beans.factory.annotation.Value(
      "${APP_TIMEZONE:Asia/Kolkata}"
    ) String zone
  ) {
    this.db = db;
    this.firebase = firebase;
    this.browser = browser;
    this.zone = ZoneId.of(zone);
  }

  static long insert(JdbcTemplate db, String sql, Object... args) {
    var key = new GeneratedKeyHolder();
    db.update(c -> {
      var ps = c.prepareStatement(sql, new String[] { "id" });
      for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
      return ps;
    }, key);
    return key.getKey().longValue();
  }

  static final String ACTIVE = """
  from employees e join users u on u.id=e.account_id join departments d on d.id=e.department_id
  where u.enabled=true and e.deleted_at is null
  """;

  @GetMapping("/employee/celebration")
  Map<String, Object> celebration(Authentication auth) {
    var today = LocalDate.now(zone);
    return db.queryForObject(
      "select e.id,e.person,e.date_of_birth " + ACTIVE + " and u.id=?",
      (r, i) -> {
        var dob = r.getObject(3, LocalDate.class);
        return Map.<String, Object>of(
          "name",
          r.getString(2),
          "owner",
          r.getLong(1),
          "birthday",
          dob != null && MonthDay.from(dob).equals(MonthDay.from(today)),
          "tomorrow",
          today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),
          "config",
          firebase.config()
        );
      },
      Long.valueOf(auth.getName())
    );
  }

  record Device(
    @NotBlank @Size(min = 32, max = 64) String installation,
    @NotBlank @Size(min = 30, max = 2048) String token
  ) {}

  @PostMapping("/employee/device")
  @Transactional
  void device(Authentication auth, @Valid @RequestBody Device device) {
    require(!firebase.config().isEmpty(), "Firebase is unavailable");
    long owner = db.queryForObject(
      "select e.id " + ACTIVE + " and u.id=? for update",
      Long.class,
      Long.valueOf(auth.getName())
    );
    db.update(
      "delete from fcm_device where (installation=? or token=?) and (employee_id<>? or installation<>?)",
      device.installation,
      device.token,
      owner,
      device.installation
    );
    if (
      db.update(
        "update fcm_device set token=?, refreshed=? where installation=? and employee_id=?",
        device.token,
        System.currentTimeMillis(),
        device.installation,
        owner
      ) == 0
    ) db.update(
      "insert into fcm_device(employee_id,installation,token,refreshed) values(?,?,?,?)",
      owner,
      device.installation,
      device.token,
      System.currentTimeMillis()
    );
  }

  @DeleteMapping("/employee/device/{installation}")
  void remove(Authentication auth, @PathVariable String installation) {
    db.update(
      "delete from fcm_device where installation=? and employee_id in (select id from employees where account_id=?)",
      installation,
      Long.valueOf(auth.getName())
    );
  }

  @GetMapping("/admin/push")
  Map<String, Object> list(@RequestParam(defaultValue = "0") int page) {
    require(page >= 0 && page <= 100000, "Invalid page");
    var jobs = db.queryForList(
      "select * from push_job order by id desc limit 30 offset ?",
      page * 30
    );
    for (var j : jobs) {
      var id = j.get("id");
      j.put(
        "targets",
        db.queryForList(
          "select employee_id from push_target where job=?",
          Long.class,
          id
        )
      );
      j.putAll(
        db.queryForMap(
          """
          select count(case when d.state='Sent' then 1 end) as successes,
          count(case when d.state='Failed' then 1 end) as failures,
          count(case when d.state in ('Queued','Processing') then 1 end) as pending,
          max(d.sent) as last_sent from push_run r join push_delivery d on d.occurrence=r.id where r.job=?
          """,
          id
        )
      );
    }
    return Map.of(
      "zone",
      zone.getId(),
      "ready",
      !firebase.config().isEmpty() || browser.available(),
      "jobs",
      jobs,
      "people",
      db.queryForList(
        "select e.id,e.code,e.person,d.label, " +
        "(select count(*) from push_subscriptions s where s.account_id=e.account_id) + " +
        (firebase.config().isEmpty() ? "0" : "(select count(*) from fcm_device f where f.employee_id=e.id)") +
        " as registrations " + ACTIVE + " order by e.code"
      )
    );
  }

  @GetMapping("/admin/push/{id}")
  List<Map<String, Object>> history(
    @PathVariable long id,
    @RequestParam(defaultValue = "0") int page
  ) {
    require(page >= 0 && page <= 100000, "Invalid page");
    return db.queryForList(
      """
      select r.title,r.body,r.scheduled,r.interval_min,d.state,d.sent,d.attempts,d.failure_reason,e.code,e.person
      from push_run r join push_delivery d on d.occurrence=r.id join employees e on e.id=d.employee_id
      where r.job=? order by d.id desc limit 50 offset ?
      """,
      id,
      page * 50
    );
  }

  record Draft(
    Long id,
    @NotBlank @Size(max = 120) String title,
    @NotBlank @Size(max = 750) String body,
    @NotEmpty @Size(max = 5000) Set<@NotNull Long> targets,
    LocalDateTime start,
    LocalDateTime end,
    @Min(0) @Max(525600) int minutes,
    @Min(1) @Max(10000) int limit
  ) {}

  @PostMapping("/admin/push")
  @Transactional
  long save(@Valid @RequestBody Draft d) {
    long now = System.currentTimeMillis();
    long start =
      d.start == null ? now : d.start.atZone(zone).toInstant().toEpochMilli();
    Long end =
      d.end == null ? null : d.end.atZone(zone).toInstant().toEpochMilli();
    require(
      start >= now && (end == null || end > start),
      "Choose a future time and a later end"
    );
    require(d.minutes > 0 || d.limit == 1, "Choose a repeat interval");
    long id;
    if (d.id == null) {
      id = insert(
        db,
        "insert into push_job(title,body,starts,until_ms,interval_min,max_runs,next_ms,state) values(?,?,?,?,?,?,?,'Scheduled')",
        d.title,
        d.body,
        start,
        end,
        d.minutes,
        d.limit,
        start
      );
    } else {
      id = d.id;
      require(
        db.update(
          """
          update push_job set title=?,body=?,starts=?,until_ms=?,interval_min=?,max_runs=?,next_ms=?,runs=0
          where id=? and state in ('Scheduled','Paused') and birthday=false
          """,
          d.title,
          d.body,
          start,
          end,
          d.minutes,
          d.limit,
          start,
          id
        ) == 1,
        "Schedule is no longer editable"
      );
      db.update("delete from push_target where job=?", id);
    }
    var active = new HashSet<>(
      db.queryForList("select e.id " + ACTIVE, Long.class)
    );
    require(active.containsAll(d.targets), "Choose active employees");
    db.batchUpdate(
      "insert into push_target(job,employee_id) values(?,?)",
      d.targets,
      100,
      (ps, target) -> {
        ps.setLong(1, id);
        ps.setLong(2, target);
      }
    );
    return id;
  }

  @PostMapping("/admin/push/{id}/{action}")
  void change(@PathVariable long id, @PathVariable String action) {
    String state = switch (action) {
      case "pause" -> "Paused";
      case "resume" -> "Scheduled";
      default -> "Cancelled";
    };
    require(
      Set.of("pause", "resume", "delete").contains(action),
      "Unknown action"
    );
    require(
      db.update(
        "update push_job set state=? where id=? and state in ('Scheduled','Paused') and birthday=false",
        state,
        id
      ) == 1,
      "Schedule is no longer active"
    );
  }
}
