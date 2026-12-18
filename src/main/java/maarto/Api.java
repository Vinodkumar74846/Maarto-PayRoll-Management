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
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

class Download {

  static ResponseEntity<byte[]> file(String name, String type, byte[] data) {
    return ResponseEntity.ok()
      .contentType(MediaType.parseMediaType(type))
      .header("Content-Disposition", "attachment; filename=\"" + name + "\"")
      .body(data);
  }

  static ResponseEntity<byte[]> pdf(long id, byte[] data) {
    return file("payslip-" + id + ".pdf", "application/pdf", data);
  }
}

@Service
class Reports {

  private final DirectoryService directory;

  Reports(DirectoryService directory) {
    this.directory = directory;
  }

  PageView<Map<String, Object>> rows(String type, Query query, boolean export) {
    long total;
    List<Map<String, Object>> result = new ArrayList<>();
    if (type.equals("attendance")) {
      var page = directory.attendance(query, false, export);
      total = page.total();
      result.addAll(page.items().stream().map(this::attendanceRow).toList());
    } else {
      require(List.of("payroll", "pf", "sunday-payments").contains(type), "Invalid report");
      var page = directory.payroll(query, false, false, export);
      total = page.total();
      for (var r : page.items()) {
        var s = r.data();
        var row = base(s.attendance());
        row.put("state", r.state());
        switch (type) {
          case "pf" -> {
            row.put("employeePF", s.deductions().get("Employee PF"));
            row.put("employerPF", s.employerPf());
          }
          case "sunday-payments" -> {
            row.put("sundays", s.attendance().sundays());
            row.put("sundayPay", s.earnings().get("Sunday pay"));
          }
          default -> {
            row.put("gross", s.gross());
            row.put("deducted", s.deducted());
            row.put("net", s.net());
          }
        }
        result.add(row);
      }
    }
    return new PageView<>(result, total);
  }

  private Map<String, Object> base(Attendance a) {
    Map<String, Object> r = new LinkedHashMap<>();
    r.put("period", a.period());
    r.put("code", a.code());
    r.put("person", a.person());
    return r;
  }

  byte[] csv(String type, Query query) {
    return csv(rows(type, query, true).items());
  }

  byte[] employeeAttendanceCsv(Query query) {
    return csv(directory.attendance(query, true, true).items().stream().map(this::attendanceRow).toList());
  }

  byte[] employeeCsv(Query query) {
    return csv(
      directory.employees(query, true).items().stream().map(profile -> {
        var data = profile.data();
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("employeeId", data.code());
        row.put("name", data.person());
        row.put("email", data.email());
        row.put("designation", data.designation());
        row.put("department", data.department());
        row.put("dateOfBirth", data.dateOfBirth());
        row.put("joinedDate", data.joined());
        row.put(
          "accountStatus",
          profile.deletedAt() == null ? profile.enabled() ? "ACTIVE" : "INACTIVE" : "DELETED"
        );
        row.put("area", data.area());
        row.put("city", data.city());
        row.put("pincode", data.pincode());
        row.put("state", data.state());
        row.put("bankName", data.bank());
        row.put("bankAccountNumber", data.numberText());
        row.put("ifsc", data.ifsc());
        row.put("pan", data.pan());
        row.put("uan", data.uan());
        row.put("pfMemberId", data.member());
        row.put("grossSalary", data.gross());
        row.put("basicSalary", data.basic());
        row.put("pfApplicable", data.applicable());
        row.put("deletedAt", profile.deletedAt());
        return row;
      }).toList()
    );
  }

  private byte[] csv(List<Map<String, Object>> data) {
    require(!data.isEmpty(), "No rows to export");
    var output = new StringWriter();
    try (var csv = new CSVPrinter(output, CSVFormat.DEFAULT)) {
      csv.printRecord(data.getFirst().keySet());
      for (var row : data)
        csv.printRecord(
          row
            .values()
            .stream()
            .map(v -> v instanceof String s && s.stripLeading().matches("(?s)^[=+@-].*") ? "'" + s : v)
            .toList()
        );
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
    return output.toString().getBytes(StandardCharsets.UTF_8);
  }

  private Map<String, Object> attendanceRow(Attendance a) {
    var row = base(a);
    row.put("scheduled", a.scheduled());
    row.put("present", a.present());
    row.put("paid", a.paid());
    row.put("unpaid", a.unpaid());
    row.put("halves", a.halves());
    row.put("loss", a.loss());
    row.put("sundays", a.sundays());
    return row;
  }
}

@RestController
@Validated
@RequestMapping("/api/v1/admin")
@PreAuthorize("hasRole('ADMIN')")
class AdminApi {

  private final EmployeeRetention retention;
  private final Office office;
  private final AttendanceService attendance;
  private final PayrollService payroll;
  private final Reports reports;

  private final DirectoryService directory;

  AdminApi(
    EmployeeRetention retention,
    DirectoryService directory,
    Office office,
    AttendanceService attendance,
    PayrollService payroll,
    Reports reports
  ) {
    this.retention = retention;
    this.directory = directory;
    this.office = office;
    this.attendance = attendance;
    this.payroll = payroll;
    this.reports = reports;
  }

  @GetMapping("/profile")
  Map<String, String> adminProfile() {
    return office.adminProfile();
  }

  @GetMapping("/settings")
  Settings settings() {
    return office.settings();
  }

  @GetMapping("/dashboard")
  Map<String, Object> dashboard() {
    return directory.dashboard();
  }

  @PutMapping("/settings")
  Settings configure(@Valid @RequestBody Settings s) {
    return office.configure(s);
  }

  @GetMapping("/employees")
  PageView<Profile> employees(@ParameterObject Query q) {
    return directory.employees(q);
  }

  @GetMapping("/employees/export")
  ResponseEntity<byte[]> employeeExport(@ParameterObject Query q) {
    return Download.file("employees.csv", "text/csv", reports.employeeCsv(q));
  }

  @GetMapping("/employees/options")
  List<EmployeeOption> employeeOptions() {
    return directory.employeeOptions();
  }

  @GetMapping("/employees/{id}")
  Profile employee(@PathVariable long id) {
    return office.get(id);
  }

  @PostMapping("/employees")
  Profile create(@Valid @RequestBody Edit e) {
    return office.save(null, e);
  }

  @PutMapping("/employees/{id}")
  Profile update(@PathVariable long id, @Valid @RequestBody Edit e) {
    return office.save(id, e);
  }

  @PatchMapping("/employees/{id}/status")
  Profile status(@PathVariable long id, @RequestParam boolean enabled) {
    return office.status(id, enabled);
  }

  @DeleteMapping("/employees/{id}")
  Profile archive(@PathVariable long id) {
    return office.archive(id);
  }

  @PostMapping("/employees/{id}/restore")
  Profile restore(@PathVariable long id) {
    return office.restore(id);
  }

  @DeleteMapping("/employees/{id}/permanent")
  void permanentlyDelete(@PathVariable long id, @RequestParam long version, @RequestParam String confirmCode) {
    retention.deleteConfirmed(id, version, confirmCode);
  }

  @GetMapping("/attendance")
  PageView<Attendance> attendance(@ParameterObject Query q) {
    return directory.attendance(q, false, false);
  }

  @GetMapping("/attendance/schedule")
  Schedule schedule(@RequestParam String code, @RequestParam String period) {
    return attendance.schedule(code, period);
  }

  @PostMapping("/attendance/manual")
  Attendance manual(@Valid @RequestBody Entry x) {
    return attendance.save(null, x);
  }

  @PutMapping("/attendance/{id}")
  Attendance edit(@PathVariable long id, @Valid @RequestBody Entry x) {
    return attendance.save(id, x);
  }

  @DeleteMapping("/attendance/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void deleteAttendance(@PathVariable long id, @RequestParam long version) {
    attendance.delete(id, version);
  }

  @PostMapping("/attendance/bulk")
  List<Attendance> bulk(@RequestBody @NotEmpty List<@Valid @NotNull Entry> rows) {
    return attendance.bulk(rows);
  }

  @GetMapping("/attendance/template")
  ResponseEntity<byte[]> template() {
    return Download.file(
      "attendance.csv",
      "text/csv",
      (AttendanceReader.HEADER + "\r\n").getBytes(StandardCharsets.UTF_8)
    );
  }

  @PostMapping(value = "/attendance/import/preview", consumes = "multipart/form-data")
  Upload preview(@RequestPart MultipartFile file) {
    return attendance.upload(file, null);
  }

  @PostMapping(value = "/attendance/import/confirm", consumes = "multipart/form-data")
  Upload confirm(@RequestPart MultipartFile file, @RequestParam String digest) {
    return attendance.upload(file, digest);
  }

  @PostMapping("/payroll/calculate")
  Result calculate(@RequestBody @Valid Request x) {
    return payroll.calculate(x);
  }

  @PostMapping("/payroll/bulk-calculate")
  List<Result> calculateAll(@RequestBody @NotEmpty List<@Valid @NotNull Request> rows) {
    return payroll.bulk(rows);
  }

  @GetMapping("/payroll")
  PageView<Result> payroll(@ParameterObject Query q) {
    return directory.payroll(q, false, false, false);
  }

  @GetMapping("/payroll/{id}")
  Result pay(@PathVariable long id) {
    return payroll.get(id);
  }

  @PostMapping("/payroll/{id}/approve")
  void approve(@PathVariable long id, @RequestParam long version) {
    payroll.transition(id, "approve", version);
  }

  @PostMapping("/payroll/{id}/publish")
  void publish(@PathVariable long id, @RequestParam long version) {
    payroll.transition(id, "publish", version);
  }

  @PostMapping("/payroll/{id}/reopen")
  void reopen(@PathVariable long id, @RequestParam long version) {
    payroll.transition(id, "reopen", version);
  }

  @PostMapping("/payroll/{id}/mark-paid")
  void markpaid(@PathVariable long id, @RequestParam long version) {
    payroll.transition(id, "mark-paid", version);
  }

  @GetMapping("/payslips")
  PageView<Result> slips(@ParameterObject Query q) {
    return directory.payroll(q, false, true, false);
  }

  @GetMapping("/payslips/{id}/download")
  ResponseEntity<byte[]> pdf(@PathVariable long id) {
    return Download.pdf(id, payroll.download(id, false));
  }

  @GetMapping("/payslips/bulk-download")
  ResponseEntity<byte[]> zip(@RequestParam String period) {
    return Download.file("payslips-" + period(period) + ".zip", "application/zip", payroll.zip(period));
  }

  @GetMapping({ "/reports/{type:payroll|attendance|pf|sunday-payments}" })
  PageView<Map<String, Object>> report(@PathVariable String type, @ParameterObject Query q) {
    return reports.rows(type, q, false);
  }

  @GetMapping("/reports/export")
  ResponseEntity<byte[]> export(@RequestParam String type, @ParameterObject Query q) {
    return Download.file(type + ".csv", "text/csv", reports.csv(type, q));
  }
}

@RestController
@RequestMapping("/api/v1/employee")
@PreAuthorize("hasRole('EMPLOYEE')")
class EmployeeApi {

  private final PayrollService payroll;
  private final AttendanceService attendance;
  private final Office office;

  private final DirectoryService directory;
  private final Reports reports;

  EmployeeApi(DirectoryService directory, PayrollService payroll, AttendanceService attendance, Office office, Reports reports) {
    this.payroll = payroll;
    this.attendance = attendance;
    this.directory = directory;
    this.office = office;
    this.reports = reports;
  }

  @GetMapping("/profile")
  Profile profile() {
    return office.me();
  }

  @PutMapping("/profile")
  Profile updateProfile(@Valid @RequestBody PersonalUpdate input) {
    return office.updateMyProfile(input);
  }

  @GetMapping("/attendance")
  PageView<Attendance> attendance(@ParameterObject Query q) {
    return directory.attendance(q, true, false);
  }

  @GetMapping("/attendance/export")
  ResponseEntity<byte[]> attendanceExport(@ParameterObject Query q) {
    return Download.file("attendance.csv", "text/csv", reports.employeeAttendanceCsv(q));
  }

  @GetMapping({ "/salary", "/salary/history", "/payslips" })
  PageView<Result> salary(@ParameterObject Query q) {
    return directory.payroll(q, true, true, false);
  }

  @GetMapping("/dashboard")
  EmployeeOverview dashboard() {
    return directory.employeeOverview(office.me());
  }

  @GetMapping("/payslips/{id}/download")
  ResponseEntity<byte[]> pdf(@PathVariable long id) {
    return Download.pdf(id, payroll.download(id, true));
  }
}
