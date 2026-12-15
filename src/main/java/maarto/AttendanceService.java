package maarto;

import static java.math.BigDecimal.*;
import static maarto.Check.*;

import jakarta.persistence.*;
import jakarta.validation.*;
import jakarta.validation.constraints.*;
import java.io.*;
import java.math.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import org.apache.commons.csv.*;
import org.apache.poi.ss.usermodel.*;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.http.*;
import org.springframework.stereotype.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

record Attendance(
  Long id,
  long version,
  String code,
  String person,
  String period,
  int calendarDays,
  int scheduled,
  int present,
  int sundays,
  int paid,
  int unpaid,
  int halves,
  BigDecimal loss,
  String remarks
) {}

record Entry(
  @NotBlank String code,
  @NotBlank String period,
  @NotNull @Min(0) @Max(31) Integer present,
  @NotNull @Min(0) @Max(5) Integer sundays,
  @NotNull @Min(0) @Max(31) Integer paid,
  @Min(0) @Max(31) Integer unpaid,
  @NotNull @Min(0) @Max(31) Integer halves,
  @Size(max = 500) String remarks,
  Long version
) {}

record Schedule(int calendarDays, int scheduled, int sundays) {}

record Upload(String digest, List<Attendance> rows) {}

record Group(String code, YearMonth month) {}

enum Mark {
  PRESENT,
  PAID,
  UNPAID,
  HALF,
  SUNDAY,
  OFF,
}

@Component
class AttendanceReader {

  static final String HEADER = "employeeId,date,status";

  List<List<String>> read(MultipartFile file) {
    String name = Objects.toString(file.getOriginalFilename(), "").toLowerCase(Locale.ROOT);
    List<List<String>> rows = new ArrayList<>();
    try (var stream = file.getInputStream()) {
      if (name.endsWith(".csv")) {
        try (var csv = CSVFormat.DEFAULT.parse(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
          for (var r : csv) {
            require(rows.size() < 25001, "Limit is 25,000 rows");
            rows.add(r.toList());
          }
        }
      } else {
        require(name.endsWith(".xlsx") || name.endsWith(".xls"), "Choose CSV, XLS or XLSX");
        try (var book = WorkbookFactory.create(stream)) {
          var format = new DataFormatter(Locale.ROOT);
          for (var row : book.getSheetAt(0)) {
            require(
              rows.size() < 25001 && row.getLastCellNum() == 3,
              "Expected three columns at row " + (row.getRowNum() + 1)
            );
            var date = row.getCell(1);
            String text =
              date != null && date.getCellType() == CellType.NUMERIC && DateUtil.isCellDateFormatted(date)
                ? date.getLocalDateTimeCellValue().toLocalDate().toString()
                : format.formatCellValue(date);
            rows.add(
              List.of(format.formatCellValue(row.getCell(0)), text, format.formatCellValue(row.getCell(2)))
            );
          }
        }
      }
      require(
        rows.size() > 1 && String.join(",", rows.removeFirst()).replace("\uFEFF", "").equals(HEADER),
        "Expected " + HEADER + " and daily rows"
      );
      return rows;
    } catch (ResponseStatusException e) {
      throw e;
    } catch (Exception e) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cannot read attendance file");
    }
  }
}

@Service
@Transactional
class AttendanceService {

  private final Staff staff;
  private final Months months;
  private final Cycles cycles;
  private final Payroll payroll;
  private final Days days;
  private final AttendanceReader reader;
  private final Ledger ledger;

  AttendanceService(
    Staff staff,
    Months months,
    Cycles cycles,
    Payroll payroll,
    Days days,
    AttendanceReader reader,
    Ledger ledger
  ) {
    this.staff = staff;
    this.months = months;
    this.cycles = cycles;
    this.payroll = payroll;
    this.days = days;
    this.reader = reader;
    this.ledger = ledger;
  }

  private boolean sunday(LocalDate d) {
    return d.getDayOfWeek() == DayOfWeek.SUNDAY;
  }

  Schedule schedule(String code, String month) {
    var e = found(staff.findByCode(code));
    return schedule(e, period(month));
  }

  private Schedule schedule(Employee e, YearMonth month) {
    require(!e.joined.isAfter(month.atEndOfMonth()), "Month precedes joining date");
    int regular = 0,
      sundays = 0;
    for (int i = 1; i <= month.lengthOfMonth(); i++) {
      var d = month.atDay(i);
      if (d.isBefore(e.joined)) continue;
      if (sunday(d)) sundays++;
      else regular++;
    }
    return new Schedule(month.lengthOfMonth(), regular, sundays);
  }

  List<Attendance> list(boolean personal) {
    var rows = personal ? months.findByEmployee(found(staff.findByAccountId(current()))) : months.findAll();
    return rows.stream().map(Mapper::attendance).toList();
  }

  Attendance save(Long id, Entry input) {
    return prepare(id, input, Map.of(), true);
  }

  void delete(long id, long version) {
    var db = ledger.db();
    var month = db.find(MonthEntry.class, id, LockModeType.PESSIMISTIC_WRITE);
    if (month == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Attendance not found");
    if (month.version != version)
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Attendance changed. Refresh and review it before deleting.");
    var pay = payroll.findByMonthly(month);
    if (pay.isPresent())
      throw new ResponseStatusException(HttpStatus.CONFLICT, "PAID".equals(pay.get().state)
        ? "Payroll is paid. Attendance is locked."
        : "In Payroll, reopen this employee's payroll for this month first. Then return to Attendance to edit or delete.");
    // Keep the original ID, payroll snapshot and any issued PDF for audit.
    db.createQuery("update Archive a set a.monthly = null where a.monthly = :month")
      .setParameter("month", month).executeUpdate();
    days.deleteByMonthly(month);
    ledger.log("Deleted attendance " + id + " for " + month.employee.code + " " + month.cycle.period);
    months.delete(month);
  }

  List<Attendance> bulk(List<Entry> entries) {
    require(!entries.isEmpty(), "Enter attendance");
    return entries
      .stream()
      .map(e -> save(null, e))
      .toList();
  }

  private Attendance prepare(Long id, Entry x, Map<LocalDate, Mark> daily, boolean commit) {
    Employee employee = found(staff.findByCode(x.code()));
    require(employee.account.enabled, "Inactive employee " + x.code());
    var month = period(x.period());
    var schedule = schedule(employee, month);
    require(x.halves() <= x.present(), "Half days must be included in days present.");
    int unpaid = schedule.scheduled() - x.present() - x.paid();
    require(unpaid >= 0, "Days present and paid leave exceed " + schedule.scheduled() + " scheduled days.");
    require(x.unpaid() == null || x.unpaid() <= unpaid, "Unpaid leave exceeds the remaining scheduled days.");
    require(x.sundays() <= schedule.sundays(), "Too many Sundays");
    MonthEntry m = id == null ? new MonthEntry() : found(months.findById(id));
    if (id != null) {
      require(
        m.employee == employee && m.cycle.period.equals(x.period()) && Objects.equals(m.version, x.version()),
        "Reload attendance"
      );
      require(payroll.findByMonthly(m).isEmpty(), "Reopen payroll before editing attendance");
      days.deleteByMonthly(m);
      m.updatedAt = Instant.now();
    } else {
      if (
        months.findByEmployeeAndCyclePeriod(employee, x.period()).isPresent()
      ) throw new ResponseStatusException(
        HttpStatus.CONFLICT,
        "Duplicate attendance for " + x.code() + " " + month
      );
      m.employee = employee;
      m.cycle = cycles.findByPeriod(x.period()).orElseGet(() -> {
        var c = new Cycle();
        c.period = x.period();
        return commit ? cycles.save(c) : c;
      });
    }
    m.calendarDays = schedule.calendarDays();
    m.scheduled = schedule.scheduled();
    m.paid = x.paid();
    m.halves = x.halves();
    // Existing month rows store full shifts separately from half-day visits.
    m.present = x.present() - x.halves();
    m.unpaid = unpaid;
    m.sundays = x.sundays();
    m.remarks = Objects.toString(x.remarks(), "");
    if (commit) {
      months.saveAndFlush(m);
      daily.forEach((date, status) -> {
        var d = new Daily();
        d.workDate = date;
        d.status = status.name();
        d.monthly = m;
        days.save(d);
      });
      ledger.log("Attendance " + m.id);
    }
    return Mapper.attendance(m);
  }

  Upload upload(MultipartFile file, String expected) {
    var grouped = new LinkedHashMap<Group, Map<LocalDate, Mark>>();
    int line = 1;
    for (var row : reader.read(file)) {
      line++;
      try {
        require(row.size() == 3, "Three columns required on line " + line);
        String code = row.get(0).strip();
        var date = LocalDate.parse(row.get(1).strip());
        var mark = Mark.valueOf(row.get(2).strip().toUpperCase(Locale.ROOT));
        require(
          sunday(date)
            ? mark == Mark.SUNDAY || mark == Mark.OFF
            : mark != Mark.SUNDAY && mark != Mark.OFF,
          "Incorrect day type on line " + line
        );
        var map = grouped.computeIfAbsent(new Group(code, YearMonth.from(date)), k -> new TreeMap<>());
        require(map.put(date, mark) == null, "Duplicate date on line " + line);
      } catch (IllegalArgumentException | DateTimeException ex) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid date or status on line " + line);
      }
    }
    String digest;
    try {
      digest = HexFormat.of().formatHex(
        java.security.MessageDigest.getInstance("SHA-256").digest(file.getBytes())
      );
    } catch (Exception ex) {
      throw new IllegalStateException(ex);
    }
    require(expected == null || digest.equals(expected), "Preview this file again");
    List<Attendance> rows = new ArrayList<>();
    grouped.forEach((g, map) -> {
      var e = staff
        .findByCode(g.code())
        .orElseThrow(() ->
          new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown employee " + g.code())
        );
      require(!Collections.min(map.keySet()).isBefore(e.joined), "Date before joining for " + g.code());
      var month = g.month();
      for (int i = 1; i <= month.lengthOfMonth(); i++) {
        var day = month.atDay(i);
        if (!day.isBefore(e.joined) && !sunday(day)) map.putIfAbsent(day, Mark.UNPAID);
      }
      var marks = map.values();
      var x = new Entry(
        g.code(),
        g.month().toString(),
        Collections.frequency(marks, Mark.PRESENT) + Collections.frequency(marks, Mark.HALF),
        Collections.frequency(marks, Mark.SUNDAY),
        Collections.frequency(marks, Mark.PAID),
        Collections.frequency(marks, Mark.UNPAID),
        Collections.frequency(marks, Mark.HALF),
        "Imported",
        null
      );
      rows.add(prepare(null, x, map, expected != null));
    });
    return new Upload(digest, rows);
  }
}
