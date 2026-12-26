package maarto;

import static maarto.PushApi.insert;

import java.time.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
class PushWorker {

  private final JdbcTemplate db;
  private final TransactionTemplate tx;
  private final FirebaseDelivery sender;
  private final PushNotifications browser;
  private final ZoneId zone;
  private LocalDate scanned;
  private long nextScan;

  PushWorker(
    JdbcTemplate db,
    TransactionTemplate tx,
    FirebaseDelivery sender,
    PushNotifications browser,
    @org.springframework.beans.factory.annotation.Value(
      "${APP_TIMEZONE:Asia/Kolkata}"
    ) String zone
  ) {
    this.db = db;
    this.tx = tx;
    this.sender = sender;
    this.browser = browser;
    this.zone = ZoneId.of(zone);
  }

  @Scheduled(fixedDelayString = "${PUSH_POLL_MS:10000}", initialDelay = 10000)
  void tick() {
    long now = System.currentTimeMillis();
    var today = LocalDate.now(zone);
    if (!today.equals(scanned) || now >= nextScan) {
      birthdays(today, now);
      scanned = today;
      nextScan = now + 3600000;
    }
    for (long id : db.queryForList(
      "select id from push_job where state='Scheduled' and next_ms<=? order by next_ms limit 50",
      Long.class,
      now
    ))
      tx.executeWithoutResult(s -> dispatch(id, now));
    // Recover abandoned leases after a process restart.
    db.update(
      "update push_delivery set state=case when attempts>=4 then 'Failed' else 'Queued' end where state='Processing' and retry_at<=?",
      now
    );
    for (long id : db.queryForList(
      "select id from push_delivery where state='Queued' and retry_at<=? order by retry_at limit 100",
      Long.class,
      now
    ))
      deliver(id);
  }

  void birthdays(LocalDate day, long now) {
    var ids = db.queryForList(
      "select e.id " +
        PushApi.ACTIVE +
        """
        and extract(month from e.date_of_birth)=? and extract(day from e.date_of_birth)=?
        and not exists(select 1 from birthday_history h where h.employee_id=e.id and h.birth_year=?)
        """,
      Long.class,
      day.getMonthValue(),
      day.getDayOfMonth(),
      day.getYear()
    );
    for (long id : ids)
      tx.executeWithoutResult(s -> {
        var names = db.queryForList(
          "select person from employees where id=? for update",
          String.class,
          id
        );
        if (
          names.isEmpty() ||
          db.queryForObject(
            "select count(*) from birthday_history where employee_id=? and birth_year=?",
            Integer.class,
            id,
            day.getYear()
          ) > 0
        ) return;
        String title = "🎂 Happy Birthday, " + names.getFirst() + "!";
        if (title.length() > 120) title = "🎂 Happy Birthday!";
        long job = insert(
          db,
          """
          insert into push_job(title,body,starts,until_ms,interval_min,max_runs,next_ms,state,birthday)
          values(?,?,?,?,0,1,?,'Scheduled',true)
          """,
          title,
          "Maarto wishes you a very Happy Birthday! May your day be filled with happiness and success. 🎉",
          now,
          day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1,
          now
        );
        db.update("insert into push_target values(?,?)", job, id);
        db.update(
          "insert into birthday_history values(?,?,?)",
          id,
          day.getYear(),
          job
        );
      });
  }

  void dispatch(long job, long now) {
    var rows = db.queryForList(
      "select * from push_job where id=? and state='Scheduled' and next_ms<=? for update",
      job,
      now
    );
    if (rows.isEmpty()) return;
    var j = rows.getFirst();
    long due = (Long) j.get("next_ms");
    Long end = (Long) j.get("until_ms");
    int minutes = (Integer) j.get("interval_min");
    long step = minutes * 60000L;
    // Coalesce missed intervals. Preserve the original cadence after downtime.
    if (step > 0) due += ((now - due) / step) * step;
    if (end != null && (due > end || now > end + 30000)) {
      db.update(
        "update push_job set state=case when runs=0 then 'Cancelled' else 'Complete' end,next_ms=null where id=?",
        job
      );
      return;
    }
    var recipients = db.queryForList(
      "select e.id " +
        PushApi.ACTIVE +
        " and e.id in (select employee_id from push_target where job=?) order by e.id for update",
      Long.class,
      job
    );
    if (recipients.isEmpty()) {
      db.update(
        "update push_job set state='Failed',next_ms=null where id=?",
        job
      );
      return;
    }
    long run = insert(
      db,
      "insert into push_run(job,scheduled,started,title,body,interval_min) values(?,?,?,?,?,?)",
      job,
      due,
      now,
      j.get("title"),
      j.get("body"),
      minutes
    );
    long inbox = insert(
      db,
      "insert into admin_announcements(title,body) values(?,?)",
      j.get("title"),
      j.get("body")
    );
    for (long employee : recipients) {
      db.update(
        "insert into admin_announcement_recipients(announcement_id,employee_id) values(?,?)",
        inbox,
        employee
      );
      int devices = sender.config().isEmpty() ? 0 : db.update(
        """
        insert into push_delivery(occurrence,employee_id,device,state,retry_at)
        select ?,employee_id,id,'Queued',? from fcm_device where employee_id=?
        """,
        run,
        now,
        employee
      );
      if (devices == 0 && browser.available()) devices = db.update(
        """
        insert into push_delivery(occurrence,employee_id,browser_device,state,retry_at)
        select ?,e.id,s.id,'Queued',? from employees e
        join push_subscriptions s on s.account_id=e.account_id where e.id=?
        """, run, now, employee
      );
      if (devices == 0) db.update(
        "insert into push_delivery(occurrence,employee_id,state,failure_reason) values(?,?,'Failed','No registered device at send time.')",
        run,
        employee
      );
    }
    boolean again =
      step > 0 &&
      (Integer) j.get("runs") + 1 < (Integer) j.get("max_runs") &&
      (end == null || due + step <= end);
    db.update(
      "update push_job set state=?,next_ms=?,runs=runs+1 where id=?",
      again ? "Scheduled" : "Complete",
      again ? due + step : null,
      job
    );
  }

  void deliver(long id) {
    long now = System.currentTimeMillis();
    if (
      db.update(
        "update push_delivery set attempts=attempts+1,state='Processing',retry_at=? where id=? and state='Queued' and retry_at<=?",
        now + 180000,
        id,
        now
      ) == 0
    ) return;
    var rows = db.queryForList(
      """
      select f.token,r.id,r.title,r.body,d.attempts,j.birthday,j.until_ms,d.browser_device,e.account_id
      from push_delivery d join push_run r on r.id=d.occurrence join push_job j on j.id=r.job
      left join fcm_device f on f.id=d.device and f.employee_id=d.employee_id
      join employees e on e.id=d.employee_id join users u on u.id=e.account_id
      and (d.browser_device is not null or f.token is not null)
      where d.id=? and u.enabled=true and e.deleted_at is null and j.state<>'Cancelled'
      """,
      id
    );
    if (rows.isEmpty()) {
      db.update("update push_delivery set state='Failed',failure_reason='Device or recipient no longer available.' where id=?", id);
      return;
    }
    var row = rows.getFirst();
    int attempt = (Integer) row.get("attempts");
    boolean birthday = (Boolean) row.get("birthday");
    String token = (String) row.get("token");
    Long subscription = (Long) row.get("browser_device");
    PhoneResult result = subscription != null ? browser.scheduled(
      subscription, (Long) row.get("account_id"), (String) row.get("title"), (String) row.get("body"),
      birthday, birthday ? (int)(((Long) row.get("until_ms") - now) / 1000) : 86400
    ) : null;
    String reason = result == null ? null : result.reason();
    String outcome = result != null ? result.state() : sender.send(
      token,
      (Long) row.get("id"),
      (String) row.get("title"),
      (String) row.get("body"),
      birthday,
      birthday ? ((Long) row.get("until_ms") - now) / 1000 : 86400
    );
    if (outcome.equals("Invalid")) {
      reason = "Firebase registration expired. Reconnect this device.";
      db.update("delete from fcm_device where token=?", token);
      outcome = "Failed";
    }
    if (attempt >= 4 && outcome.equals("Queued")) outcome = "Failed";
    if (reason == null && outcome.equals("Failed")) reason = "Firebase could not deliver the message.";
    db.update(
      "update push_delivery set failure_reason=?,state=?,sent=?,retry_at=? where id=? and attempts=?",
      reason,
      outcome,
      outcome.equals("Sent") ? System.currentTimeMillis() : null,
      now + 60000L * (1L << (attempt - 1)),
      id,
      attempt
    );
  }
}
