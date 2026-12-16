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

@MappedSuperclass
abstract class Row {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  Long id;

  @Version
  long version;

  Instant createdAt, updatedAt;

  @PrePersist
  void create() {
    createdAt = updatedAt = Instant.now();
  }

  @PreUpdate
  void update() {
    updatedAt = Instant.now();
  }
}

@Entity
@Table(name = "roles")
class Role extends Row {

  String label;
}

@Entity
@Table(name = "users")
class Account extends Row {

  String email, hash;

  @ManyToOne
  Role role;

  boolean enabled = true;
  int epoch, failures;
  long blocked;
}

@Entity
@Table(name = "refresh_tokens")
class Token extends Row {

  @ManyToOne
  Account account;

  String digest, purpose;
  long expiry;
}

@Entity
@Table(name = "push_subscriptions")
class PushSubscription extends Row {

  @ManyToOne
  Account account;

  @Column(length = 2048, nullable = false, unique = true)
  String endpoint;

  @Column(length = 200, nullable = false)
  String p256dh;

  @Column(length = 100, nullable = false)
  String auth;
}

@Entity
@Table(name = "departments")
class Department extends Row {

  String label;
}

@Entity
@Table(name = "employees")
class Employee extends Row {

  String code, person, designation, pan, uan, member;
  LocalDate joined, dateOfBirth;
  String area, city, pincode, state;
  Instant deletedAt;
  boolean enabledBeforeDeletion = true;

  @ManyToOne
  Department department;

  @OneToOne
  Account account;

  @OneToOne(mappedBy = "employee", cascade = CascadeType.ALL)
  Bank bank;

  @OneToOne(mappedBy = "employee", cascade = CascadeType.ALL)
  Salary salary;
}

@Entity
@Table(name = "bank_details")
class Bank extends Row {

  @OneToOne
  Employee employee;

  String bank, numberText, ifsc;
}

@Entity
@Table(name = "salary_structures")
class Salary extends Row {

  @OneToOne
  Employee employee;

  BigDecimal gross, basic;
  boolean applicable;
}

@Entity
@Table(name = "salary_revision_history")
class Revision extends Row {

  @ManyToOne
  Employee employee;

  String snapshot;
}

@Entity
@Table(name = "holidays")
class Holiday extends Row {

  LocalDate holiday;
}

enum Basis {
  GROSS,
  BASIC_DA,
  CEILING,
  FIXED,
}

@Entity
@Table(name = "payroll_policies")
class Policy extends Row {

  @Enumerated(EnumType.STRING)
  Basis basis;

  BigDecimal rate, employer, ceiling, fixed;
  boolean thirty;
}

@Entity
@Table(name = "company_settings")
class Company extends Row {

  String company, address;

  @ManyToOne
  Policy policy;
}

@Entity
@Table(name = "payroll_cycles")
class Cycle extends Row {

  String period;
}

@Entity
@Table(name = "monthly_attendance")
class MonthEntry extends Row {

  @ManyToOne
  Employee employee;

  @ManyToOne
  Cycle cycle;

  int calendarDays, scheduled, present, sundays, paid, unpaid, halves;
  String remarks;
}

@Entity
@Table(name = "attendance_records")
class Daily extends Row {

  @ManyToOne
  MonthEntry monthly;

  LocalDate workDate;
  String status;
}

@Entity
@Table(name = "payroll_records")
class Pay extends Row {

  BigDecimal gross, net;

  @OneToOne
  MonthEntry monthly;

  String snapshot, state;
}

@MappedSuperclass
abstract class Line extends Row {

  @ManyToOne
  Pay pay;

  String label;
  BigDecimal amount;
}

@Entity
@Table(name = "payroll_earnings")
class Earning extends Line {}

@Entity
@Table(name = "payroll_deductions")
class Deduction extends Line {}

@Entity
@Table(name = "payslips")
class Slip extends Row {

  @OneToOne
  Pay pay;

  byte[] document;
}

@Entity
@Table(name = "audit_logs")
class Audit extends Row {

  String actor, action;
}

interface Accounts extends JpaRepository<Account, Long> {
  Optional<Account> findByEmail(String email);
}

interface Tokens extends JpaRepository<Token, Long> {
  Optional<Token> findByDigestAndPurpose(String digest, String purpose);
  void deleteByAccount(Account account);
}

interface PushSubscriptions extends JpaRepository<PushSubscription, Long> {
  Optional<PushSubscription> findByEndpoint(String endpoint);
  Optional<PushSubscription> findByAccountIdAndEndpoint(long accountId, String endpoint);
  List<PushSubscription> findByAccountId(long accountId);
  long countByAccountId(long accountId);
  void deleteByAccountIdAndEndpoint(long accountId, String endpoint);
}

interface Staff extends JpaRepository<Employee, Long> {
  Optional<Employee> findByCode(String code);
  Optional<Employee> findByAccountId(long id);
}

interface Months extends JpaRepository<MonthEntry, Long> {
  Optional<MonthEntry> findByEmployeeAndCyclePeriod(Employee employee, String period);
  List<MonthEntry> findByEmployee(Employee employee);
}

interface Payroll extends JpaRepository<Pay, Long> {
  Optional<Pay> findByMonthly(MonthEntry monthly);
  List<Pay> findByMonthlyEmployeeAndStateIn(Employee employee, List<String> states);
}

interface Slips extends JpaRepository<Slip, Long> {
  Optional<Slip> findByPay(Pay pay);
}

interface Companies extends JpaRepository<Company, Long> {}

interface Cycles extends JpaRepository<Cycle, Long> {
  Optional<Cycle> findByPeriod(String period);
}

interface Departments extends JpaRepository<Department, Long> {
  Optional<Department> findByLabel(String label);
}

interface Holidays extends JpaRepository<Holiday, Long> {
  boolean existsByHoliday(LocalDate holiday);
}

interface Days extends JpaRepository<Daily, Long> {
  void deleteByMonthly(MonthEntry monthly);
}

interface Earnings extends JpaRepository<Earning, Long> {
  void deleteByPay(Pay pay);
}

interface Deductions extends JpaRepository<Deduction, Long> {
  void deleteByPay(Pay pay);
}
