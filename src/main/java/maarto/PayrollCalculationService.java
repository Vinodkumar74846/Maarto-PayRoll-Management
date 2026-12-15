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

record Adjustments(
  BigDecimal incentives,
  BigDecimal bonus,
  BigDecimal additional,
  BigDecimal esi,
  BigDecimal tds,
  BigDecimal professionalTax,
  BigDecimal advance,
  BigDecimal other
) {
  static Adjustments none() {
    return new Adjustments(ZERO, ZERO, ZERO, ZERO, ZERO, ZERO, ZERO, ZERO);
  }
}

record Request(@NotNull @Positive Long attendanceId, @NotNull LocalDate payDate, Adjustments adjustments) {}

record Snapshot(
  Person employee,
  Settings settings,
  Attendance attendance,
  LocalDate payDate,
  BigDecimal daily,
  BigDecimal employerPf,
  Map<String, BigDecimal> earnings,
  Map<String, BigDecimal> deductions,
  BigDecimal gross,
  BigDecimal deducted,
  BigDecimal net
) {}

record Result(long id, long version, String state, Snapshot data) {}

@Service
public class PayrollCalculationService {

  private BigDecimal money(BigDecimal amount) {
    return amount.setScale(2, RoundingMode.HALF_UP);
  }

  private BigDecimal amount(BigDecimal n) {
    if (n == null) return money(ZERO);
    require(n.signum() >= 0 && n.scale() <= 2 && n.compareTo(TEN.pow(13)) < 0, "Invalid adjustment");
    return money(n);
  }

  private BigDecimal days(BigDecimal salary, BigDecimal count, int divisor) {
    return salary.multiply(count).divide(valueOf(divisor), 2, RoundingMode.HALF_UP);
  }

  Snapshot calculate(Person e, Settings s, Attendance a, LocalDate date, Adjustments input) {
    var x = input == null ? Adjustments.none() : input;
    int divisor = a.scheduled();
    require(divisor > 0, "Cannot calculate pay for a month with no scheduled working days.");
    var wage = switch (s.basis()) {
      case BASIC_DA -> e.basic();
      case CEILING -> e.basic().min(s.ceiling());
      default -> e.gross();
    };
    if (!e.applicable()) wage = ZERO;
    else require(wage.signum() > 0, "PF wage basis must be positive");
    var pf =
      e.applicable() && s.basis() == Basis.FIXED ? s.fixed() : wage.multiply(s.rate()).movePointLeft(2);
    var earnings = new LinkedHashMap<String, BigDecimal>();
    earnings.put("Monthly salary", money(e.gross()));
    earnings.put("Sunday pay", days(e.gross(), valueOf(a.sundays()), divisor));
    earnings.put("Incentives", amount(x.incentives()));
    earnings.put("Bonus", amount(x.bonus()));
    earnings.put("Additional earnings", amount(x.additional()));
    var deductions = new LinkedHashMap<String, BigDecimal>();
    deductions.put("Employee PF", money(pf));
    deductions.put("Unpaid leave", days(e.gross(), valueOf(a.unpaid()), divisor));
    deductions.put("Half-day deduction", days(e.gross(), valueOf(a.halves()), divisor * 2));
    deductions.put("ESI", amount(x.esi()));
    deductions.put("TDS", amount(x.tds()));
    deductions.put("Professional tax", amount(x.professionalTax()));
    deductions.put("Advance recovery", amount(x.advance()));
    deductions.put("Other deductions", amount(x.other()));
    var gross = earnings.values().stream().reduce(ZERO, BigDecimal::add);
    var deducted = deductions.values().stream().reduce(ZERO, BigDecimal::add);
    require(gross.compareTo(deducted) >= 0, "Deductions exceed earnings");
    return new Snapshot(
      e,
      s,
      a,
      date,
      days(e.gross(), ONE, divisor),
      money(wage.multiply(s.employer()).movePointLeft(2)),
      earnings,
      deductions,
      gross,
      deducted,
      gross.subtract(deducted)
    );
  }
}
