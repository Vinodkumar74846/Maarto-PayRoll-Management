package maarto;

import static java.math.BigDecimal.*;
import static maarto.Check.*;

import jakarta.persistence.*;
import jakarta.validation.*;
import jakarta.validation.constraints.*;
import java.io.*;
import java.math.*;
import java.time.*;
import java.util.*;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.http.*;
import org.springframework.stereotype.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

record Person(
  @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{1,32}") String code,
  @NotBlank @Size(max = 120) String person,
  @NotBlank @Email @Size(max = 200) String email,
  @NotBlank @Size(max = 120) String department,
  @NotBlank @Size(max = 120) String designation,
  @NotNull @PastOrPresent LocalDate joined,
  @Past LocalDate dateOfBirth,
  @NotNull @Size(max = 30) String pan,
  @NotNull @Size(max = 30) String uan,
  @NotNull @Size(max = 50) String member,
  @NotNull @Size(max = 120) String bank,
  @NotNull @Size(max = 50) String numberText,
  @NotNull @Size(max = 20) String ifsc,
  @Size(max = 120) String area,
  @Size(max = 120) String city,
  @Size(max = 20) String pincode,
  @Size(max = 120) String state,
  @NotNull @Positive @Digits(integer = 13, fraction = 2) BigDecimal gross,
  @NotNull @PositiveOrZero @Digits(integer = 13, fraction = 2) BigDecimal basic,
  boolean applicable
) {
  Person(
    String code,
    String person,
    String email,
    String department,
    String designation,
    LocalDate joined,
    String pan,
    String uan,
    String member,
    String bank,
    String numberText,
    String ifsc,
    BigDecimal gross,
    BigDecimal basic,
    boolean applicable
  ) {
    this(
      code, person, email, department, designation, joined, null, pan, uan, member, bank, numberText,
      ifsc, "", "", "", "", gross, basic, applicable
    );
  }
}

record Edit(@Valid @NotNull Person data, String password, Long version) {}

record Profile(long id, long version, boolean enabled, Instant deletedAt, Person data) {}

record PersonalUpdate(
  @NotNull Long version,
  @Past LocalDate dateOfBirth,
  @NotNull @Size(max = 30) String pan,
  @NotNull @Size(max = 120) String area,
  @NotNull @Size(max = 120) String city,
  @NotNull @Size(max = 20) String pincode,
  @NotNull @Size(max = 120) String state
) {}

final class EmployeeLimits {

  static final int MAX_EMPLOYEES = 50;

  private EmployeeLimits() {}
}

record Settings(
  @NotBlank @Size(max = 150) String company,
  @NotNull @Size(max = 250) String address,
  @NotNull Basis basis,
  @NotNull @Min(0) @Max(100) @Digits(integer = 3, fraction = 3) BigDecimal rate,
  @NotNull @Min(0) @Max(100) @Digits(integer = 3, fraction = 3) BigDecimal employer,
  @NotNull @PositiveOrZero @Digits(integer = 13, fraction = 2) BigDecimal ceiling,
  @NotNull @PositiveOrZero @Digits(integer = 13, fraction = 2) BigDecimal fixed,
  boolean thirty,
  long version
) {}

class Mapper {

  static Profile profile(Employee e) {
    return new Profile(
      e.id,
      e.version,
      e.account.enabled,
      e.deletedAt,
      new Person(
        e.code,
        e.person,
        e.account.email,
        e.department.label,
        e.designation,
        e.joined,
        e.dateOfBirth,
        e.pan,
        e.uan,
        e.member,
        e.bank.bank,
        e.bank.numberText,
        e.bank.ifsc,
        e.area,
        e.city,
        e.pincode,
        e.state,
        e.salary.gross,
        e.salary.basic,
        e.salary.applicable
      )
    );
  }

  static Settings settings(Company c) {
    var p = c.policy;
    return new Settings(
      c.company,
      c.address,
      p.basis,
      p.rate,
      p.employer,
      p.ceiling,
      p.fixed,
      p.thirty,
      c.version
    );
  }

  static Attendance attendance(MonthEntry m) {
    return new Attendance(
      m.id,
      m.version,
      m.employee.code,
      m.employee.person,
      m.cycle.period,
      m.calendarDays,
      m.scheduled,
      m.present + m.halves,
      m.sundays,
      m.paid,
      m.unpaid,
      m.halves,
      valueOf(m.unpaid).add(valueOf(m.halves).multiply(new BigDecimal("0.5"))),
      m.remarks
    );
  }
}

@Service
@Transactional
class Office {

  final Staff staff;
  final Companies companies;
  private final Accounts accounts;
  private final Departments departments;
  private final Ledger ledger;
  private final IdentityService identity;

  Office(
    Staff staff,
    Companies companies,
    Accounts accounts,
    Departments departments,
    Ledger ledger,
    IdentityService identity
  ) {
    this.staff = staff;
    this.companies = companies;
    this.accounts = accounts;
    this.departments = departments;
    this.ledger = ledger;
    this.identity = identity;
  }

  Map<String, String> adminProfile() {
    var account = found(accounts.findById(current()));
    return Map.of("name", "Admin", "email", account.email, "role", account.role.label);
  }

  Settings settings() {
    return Mapper.settings(found(companies.findById(1L)));
  }

  Settings configure(Settings s) {
    require(s.basis() != Basis.CEILING || s.ceiling().signum() > 0, "Set the wage ceiling");
    require(s.basis() != Basis.FIXED || s.fixed().signum() > 0, "Set the fixed contribution");
    var c = found(companies.findById(1L));
    require(c.version == s.version(), "Reload settings");
    var p = new Policy();
    p.rate = s.rate();
    p.employer = s.employer();
    p.thirty = s.thirty();
    p.basis = s.basis();
    p.fixed = s.fixed();
    p.ceiling = s.ceiling();
    ledger.db().persist(p);
    c.policy = p;
    c.company = s.company();
    c.address = s.address();
    ledger.log("Updated policy " + p.id);
    return Mapper.settings(companies.saveAndFlush(c));
  }

  Profile me() {
    return Mapper.profile(found(staff.findByAccountId(current())));
  }

  Profile updateMyProfile(PersonalUpdate input) {
    var employee = found(staff.findByAccountId(current()));
    require(employee.version == input.version(), "Your profile changed. Reload before editing.");
    employee.dateOfBirth = input.dateOfBirth();
    employee.pan = input.pan().strip().toUpperCase(Locale.ROOT);
    employee.area = input.area().strip();
    employee.city = input.city().strip();
    employee.pincode = input.pincode().strip();
    employee.state = input.state().strip();
    employee.updatedAt = Instant.now();
    staff.flush();
    ledger.log("Updated own profile " + employee.id);
    return Mapper.profile(employee);
  }

  Profile get(long id) {
    return Mapper.profile(found(staff.findById(id)));
  }

  List<Profile> list() {
    return staff.findAll().stream().map(Mapper::profile).toList();
  }

  Profile status(long id, boolean enabled) {
    var e = found(staff.findById(id));
    require(e.deletedAt == null, "Restore employee before changing account status");
    e.account.enabled = enabled;
    identity.revoke(e.account);
    e.updatedAt = Instant.now();
    ledger.log("Employee " + id + " active " + enabled);
    staff.flush();
    return Mapper.profile(e);
  }

  Profile archive(long id) {
    var e = found(staff.findById(id));
    require(e.deletedAt == null, "Employee is already in deleted history");
    e.enabledBeforeDeletion = e.account.enabled;
    e.account.enabled = false;
    e.deletedAt = Instant.now();
    identity.revoke(e.account);
    ledger.log("Archived employee " + id);
    staff.flush();
    return Mapper.profile(e);
  }

  Profile restore(long id) {
    var e = found(staff.findById(id));
    require(e.deletedAt != null, "Employee is not in deleted history");
    require(
      e.deletedAt.isAfter(EmployeeRetention.cutoff()),
      "The 3-month restore period has expired"
    );
    e.account.enabled = e.enabledBeforeDeletion;
    e.deletedAt = null;
    identity.revoke(e.account);
    ledger.log("Restored employee " + id);
    staff.flush();
    return Mapper.profile(e);
  }

  Profile save(Long id, Edit input) {
    var d = input.data();
    if (id == null) {
      require(
        staff.count() < EmployeeLimits.MAX_EMPLOYEES,
        "You can add up to " + EmployeeLimits.MAX_EMPLOYEES + " employees"
      );
    }
    require(d.basic().compareTo(d.gross()) <= 0, "Basic plus DA exceeds gross");
    var e = id == null ? new Employee() : found(staff.findById(id));
    boolean emailChanged = false;
    if (id == null) {
      e.account = identity.create(d.email(), input.password(), 2);
      e.bank = new Bank();
      e.bank.employee = e;
      e.salary = new Salary();
      e.salary.employee = e;
      e.code = d.code();
      e.enabledBeforeDeletion = true;
    } else {
      require(e.deletedAt == null, "Restore employee before editing");
      require(Objects.equals(e.version, input.version()), "Reload employee before editing");
      require(e.code.equals(d.code()), "Employee code is permanent");
      String email = d.email().toLowerCase(Locale.ROOT);
      if (!e.account.email.equals(email)) {
        e.account.email = email;
        emailChanged = true;
      }
      e.updatedAt = Instant.now();
    }
    e.person = d.person();
    e.designation = d.designation();
    e.joined = d.joined();
    e.dateOfBirth = d.dateOfBirth();
    e.pan = d.pan();
    e.uan = d.uan();
    e.member = d.member();
    e.department = departments.findByLabel(d.department()).orElseGet(() -> {
      var dep = new Department();
      dep.label = d.department();
      return departments.save(dep);
    });
    e.bank.bank = d.bank();
    e.bank.numberText = d.numberText();
    e.bank.ifsc = d.ifsc();
    e.area = Objects.requireNonNullElse(d.area(), "");
    e.city = Objects.requireNonNullElse(d.city(), "");
    e.pincode = Objects.requireNonNullElse(d.pincode(), "");
    e.state = Objects.requireNonNullElse(d.state(), "");
    e.salary.gross = d.gross();
    e.salary.basic = d.basic();
    e.salary.applicable = d.applicable();
    if (id != null && input.password() != null && !input.password().isBlank()) {
      identity.changePassword(e.account, input.password());
    } else if (emailChanged) {
      identity.revoke(e.account);
    }
    staff.saveAndFlush(e);
    var revision = new Revision();
    revision.employee = e;
    revision.snapshot = ledger.encode(
      Map.of("gross", d.gross(), "basic", d.basic(), "applicable", d.applicable())
    );
    ledger.db().persist(revision);
    ledger.log("Saved employee " + e.id);
    return Mapper.profile(e);
  }

  void demo() {
    var demoEmployees = List.of(
      new Person(
        "EMP001",
        "Jai",
        "emp01@maarto.com",
        "Operations",
        "Associate",
        LocalDate.of(2023, 1, 1),
        "",
        "",
        "",
        "",
        "",
        "",
        valueOf(18000),
        valueOf(9000),
        true
      ),
      new Person(
        "EMP002",
        "Vinod",
        "emp02@maarto.com",
        "Finance",
        "Finance Assistant",
        LocalDate.of(2024, 3, 18),
        "",
        "",
        "",
        "",
        "",
        "",
        valueOf(25000),
        valueOf(12500),
        true
      ),
      new Person(
        "EMP003",
        "Sireesha",
        "emp03@maarto.com",
        "Human Resources",
        "HR Executive",
        LocalDate.of(2022, 8, 8),
        "",
        "",
        "",
        "",
        "",
        "",
        valueOf(30000),
        valueOf(15000),
        true
      ),
      new Person(
        "EMP004",
        "Raj",
        "emp04@maarto.com",
        "Sales",
        "Sales Executive",
        LocalDate.of(2025, 1, 6),
        "",
        "",
        "",
        "",
        "",
        "",
        valueOf(28000),
        valueOf(14000),
        true
      ),
      new Person(
        "EMP005",
        "Gopi",
        "emp05@maarto.com",
        "Operations",
        "Operations Assistant",
        LocalDate.of(2024, 6, 3),
        "",
        "",
        "",
        "",
        "",
        "",
        valueOf(22000),
        valueOf(11000),
        true
      ),
      new Person(
        "EMP006",
        "Lokesh",
        "emp06@maarto.com",
        "Technology",
        "Support Analyst",
        LocalDate.of(2023, 11, 20),
        "",
        "",
        "",
        "",
        "",
        "",
        valueOf(35000),
        valueOf(17500),
        true
      ),
      new Person(
        "EMP007",
        "Naveen",
        "emp07@maarto.com",
        "Finance",
        "Accounts Executive",
        LocalDate.of(2022, 4, 11),
        "",
        "",
        "",
        "",
        "",
        "",
        valueOf(40000),
        valueOf(20000),
        true
      ),
      new Person(
        "EMP008",
        "Siri",
        "emp08@maarto.com",
        "Human Resources",
        "HR Assistant",
        LocalDate.of(2025, 2, 10),
        "",
        "",
        "",
        "",
        "",
        "",
        valueOf(26000),
        valueOf(13000),
        true
      )
    );
    Map<String, String> legacyEmails = Map.of(
      "EMP001",
      "employee@maarto.test",
      "EMP002",
      "employee2@maarto.test",
      "EMP003",
      "employee3@maarto.test",
      "EMP004",
      "employee4@maarto.test"
    );
    for (var person : demoEmployees) {
      var existing = staff.findByCode(person.code());
      if (existing.isPresent()) {
        String oldEmail = legacyEmails.get(person.code());
        var employee = existing.get();
        if (oldEmail != null && employee.account.email.equals(oldEmail)) {
          save(employee.id, new Edit(person, null, employee.version));
        }
        if (employee.account.email.equals(person.email())) {
          identity.migrateDemoPassword(employee.account, "DemoMaarto!2026", "Maarto@2026");
        }
      } else if (accounts.findByEmail(person.email()).isEmpty()) {
        save(null, new Edit(person, "Maarto@2026", null));
      }
    }
  }
}
