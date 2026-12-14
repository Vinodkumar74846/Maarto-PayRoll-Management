package maarto;

import static java.math.BigDecimal.*;
import static maarto.Check.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.*;
import jakarta.validation.*;
import jakarta.validation.constraints.*;
import java.io.*;
import java.math.*;
import java.time.*;
import java.util.*;
import org.slf4j.LoggerFactory;
import org.springframework.boot.*;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.http.*;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@SpringBootApplication
public class Application {

  public static void main(String[] args) {
    var app = new SpringApplication(Application.class);
    app.addInitializers(context -> ProductionSettings.configure(context.getEnvironment()));
    app.run(args);
  }

  @Bean
  ApplicationRunner seed(
    Environment env,
    IdentityService identity,
    Office office,
    DemoPayrollData demoPayrollData
  ) {
    return args -> {
      boolean dev = env.matchesProfiles("dev");
      boolean defaultDemoAdmin = dev && !env.containsProperty("ADMIN_EMAIL") && !env.containsProperty("ADMIN_PASSWORD");
      String email = env.getProperty("ADMIN_EMAIL", dev ? "Admin@maarto.com" : null);
      String password = env.getProperty("ADMIN_PASSWORD", dev ? "Admin@2026" : null);
      if (defaultDemoAdmin) {
        identity.migrateDemoAdminCredentials(
          "admin@maarto.test",
          email,
          password
        );
      }
      if (email != null && password != null) identity.bootstrap(email, password);
      if (dev) {
        office.demo();
        if (env.getProperty("app.demo-data.payroll", Boolean.class, true)) demoPayrollData.seed();
      }
    };
  }
}

@Service
class DemoPayrollData {

  private final Staff staff;
  private final Months months;
  private final AttendanceService attendance;
  private final PayrollService payroll;

  DemoPayrollData(Staff staff, Months months, AttendanceService attendance, PayrollService payroll) {
    this.staff = staff;
    this.months = months;
    this.attendance = attendance;
    this.payroll = payroll;
  }

  void seed() {
    YearMonth period = YearMonth.now().minusMonths(1);
    for (int i = 1; i <= 8; i++) {
      String code = String.format(Locale.ROOT, "EMP%03d", i);
      String email = String.format(Locale.ROOT, "emp%02d@maarto.com", i);
      var employee = found(staff.findByCode(code));
      if (!employee.account.enabled || !employee.account.email.equals(email)) continue;
      if (months.findByEmployeeAndCyclePeriod(employee, period.toString()).isPresent()) continue;
      Schedule schedule = attendance.schedule(code, period.toString());
      var row = attendance.save(
        null,
        new Entry(code, period.toString(), schedule.scheduled(), 0, 0, 0, 0, "Demo attendance", null)
      );
      var draft = payroll.calculate(new Request(row.id(), period.atEndOfMonth(), Adjustments.none()));
      payroll.transition(draft.id(), "approve", draft.version());
      var approved = payroll.get(draft.id());
      payroll.transition(approved.id(), "publish", approved.version());
    }
  }
}

class Check {

  static void require(boolean ok, String message) {
    if (!ok) throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, message);
  }

  static <T> T found(Optional<T> item) {
    return item.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Record not found"));
  }

  static String actor() {
    var a = SecurityContextHolder.getContext().getAuthentication();
    return a == null ? "system" : a.getName();
  }

  static long current() {
    return Long.parseLong(actor());
  }

  static YearMonth period(String value) {
    try {
      var ym = YearMonth.parse(value);
      require(ym.getYear() >= 1900 && ym.getYear() < 10000, "Invalid year");
      return ym;
    } catch (DateTimeException | NullPointerException ex) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Expected month YYYY-MM");
    }
  }
}

@Component
record Ledger(EntityManager db, ObjectMapper json) {
  void log(String action) {
    var a = new Audit();
    a.action = action;
    a.actor = actor();
    db.persist(a);
  }

  String encode(Object value) {
    try {
      return json.writeValueAsString(value);
    } catch (IOException ex) {
      throw new IllegalStateException(ex);
    }
  }

  Snapshot decode(String value) {
    try {
      return json.readValue(value, Snapshot.class);
    } catch (IOException ex) {
      throw new IllegalStateException(ex);
    }
  }
}

@RestControllerAdvice
class Errors {

  @ExceptionHandler(Exception.class)
  ResponseEntity<?> error(Exception e) {
    int code = 500;
    String message = "Unable to complete operation";
    if (e instanceof ResponseStatusException r) {
      code = r.getStatusCode().value();
      message = r.getReason();
    } else if (e instanceof org.springframework.security.access.AccessDeniedException) {
      code = 403;
      message = "Access denied";
    } else if (
      e instanceof org.springframework.dao.DataIntegrityViolationException ||
      e instanceof org.springframework.dao.OptimisticLockingFailureException
    ) {
      code = 409;
      message = "Duplicate or concurrently changed record";
    } else if (e instanceof org.springframework.web.multipart.MaxUploadSizeExceededException) {
      code = 413;
      message = "Upload exceeds 3 MB";
    } else if (e instanceof org.springframework.web.bind.MethodArgumentNotValidException v) {
      code = 400;
      var f = v.getFieldError();
      message = f == null ? "Invalid input" : f.getField() + " " + f.getDefaultMessage();
    } else if (e instanceof org.springframework.web.ErrorResponse er) {
      code = er.getStatusCode().value();
      message = "Invalid request";
    } else if (e instanceof IllegalArgumentException || e instanceof ConstraintViolationException) {
      code = 400;
      message = "Invalid input";
    }
    if (code >= 500) LoggerFactory.getLogger(Errors.class).error(
      "Operation failed: {}",
      e.getClass().getName()
    );
    return ResponseEntity.status(code).body(
      Map.of("status", code, "message", Objects.toString(message, "Request failed"))
    );
  }
}
