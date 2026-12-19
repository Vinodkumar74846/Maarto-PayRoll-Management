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
import java.util.zip.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.http.*;
import org.springframework.stereotype.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@Entity
@Table(name = "payroll_archive")
class Archive extends Row {

  @ManyToOne
  MonthEntry monthly;
  Long originalMonthlyId;

  String snapshot, state;
  byte[] document;
}

@Service
@Transactional
class PayrollService {

  private final Payroll payroll;
  private final Months months;

  private final Office office;
  private final Ledger ledger;
  private final PayrollCalculationService engine;
  private final Slips slips;
  private final PayslipPdf pdf;
  private final Earnings earnings;
  private final Deductions deductions;
  private final ApplicationEventPublisher events;

  PayrollService(
    Payroll payroll,
    Months months,
    Office office,
    Ledger ledger,
    PayrollCalculationService engine,
    Slips slips,
    PayslipPdf pdf,
    Earnings earnings,
    Deductions deductions,
    ApplicationEventPublisher events
  ) {
    this.payroll = payroll;
    this.months = months;

    this.office = office;
    this.ledger = ledger;
    this.engine = engine;
    this.slips = slips;
    this.pdf = pdf;
    this.earnings = earnings;
    this.deductions = deductions;
    this.events = events;
  }

  private Result result(Pay pay) {
    return new Result(pay.id, pay.version, pay.state, ledger.decode(pay.snapshot));
  }

  Result get(long id) {
    return result(found(payroll.findById(id)));
  }

  List<Result> bulk(List<Request> inputs) {
    require(!inputs.isEmpty(), "Select attendance first");
    return inputs.stream().map(this::calculate).toList();
  }

  Result calculate(Request input) {
    MonthEntry m = found(months.findById(input.attendanceId()));
    ledger.db().lock(m, LockModeType.OPTIMISTIC);
    require(m.employee.account.enabled, "Inactive employee");
    if (payroll.findByMonthly(m).isPresent()) throw new ResponseStatusException(
      HttpStatus.CONFLICT,
      "Payroll already exists for " + m.employee.code
    );
    var data = engine.calculate(
      Mapper.profile(m.employee).data(),
      office.settings(),
      Mapper.attendance(m),
      input.payDate(),
      input.adjustments(),
      input.deductPf()
    );
    Pay p = new Pay();
    p.monthly = m;
    p.snapshot = ledger.encode(data);
    p.gross = data.gross();
    p.net = data.net();
    p.state = "DRAFT";
    payroll.save(p);
    data.earnings().forEach((name, value) -> {
      var l = new Earning();
      l.pay = p;
      l.label = name;
      l.amount = value;
      earnings.save(l);
    });
    data.deductions().forEach((name, value) -> {
      var l = new Deduction();
      l.pay = p;
      l.label = name;
      l.amount = value;
      deductions.save(l);
    });
    ledger.log("Calculated " + p.id);
    return result(p);
  }

  void transition(long id, String action, long version) {
    var p = found(payroll.findById(id));
    require(version == p.version, "Reload payroll");
    switch (action) {
      case "approve" -> {
        require(p.state.equals("DRAFT"), "Only drafts can be approved");
        var slip = new Slip();
        slip.pay = p;
        slip.document = pdf.render(result(p).data());
        slips.save(slip);
        p.state = "APPROVED";
      }
      case "publish" -> {
        require(p.state.equals("APPROVED"), "Approval required");
        p.state = "PUBLISHED";
        events.publishEvent(new PayslipPublished(p.monthly.employee.account.id));
      }
      case "mark-paid" -> {
        require(p.state.equals("PUBLISHED"), "Publication required");
        p.state = "PAID";
      }
      case "reopen" -> {
        require(!p.state.equals("PAID"), "Paid records are final");
        var history = new Archive();
        history.monthly = p.monthly;
        history.originalMonthlyId = p.monthly.id;
        history.snapshot = p.snapshot;
        history.state = p.state;
        slips.findByPay(p).ifPresent(s -> {
          history.document = s.document;
          slips.delete(s);
        });
        ledger.db().persist(history);
        earnings.deleteByPay(p);
        deductions.deleteByPay(p);
        payroll.delete(p);
      }
      default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown action");
    }
    ledger.log(action + " payroll " + id);
  }

  byte[] download(long id, boolean mine) {
    var p = found(payroll.findById(id));
    if (
      mine &&
      (!p.monthly.employee.account.id.equals(current()) || !List.of("PUBLISHED", "PAID").contains(p.state))
    ) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Payslip not found");
    return found(slips.findByPay(p)).document;
  }

  byte[] zip(String month) {
    var out = new ByteArrayOutputStream();
    try (var zip = new ZipOutputStream(out)) {
      int count = 0;
      for (var pay : ledger
        .db()
        .createQuery(
          "select p from Pay p where p.state<>'DRAFT' and p.monthly.cycle.period=:month",
          Pay.class
        )
        .setParameter("month", month)
        .getResultList()) {
        var r = result(pay);
        var a = r.data().attendance();
        if (!a.period().equals(month)) continue;
        zip.putNextEntry(new ZipEntry(a.code() + "-" + month + ".pdf"));
        zip.write(download(r.id(), false));
        zip.closeEntry();
        count++;
      }
      require(count > 0, "No approved payslips for this month");
    } catch (IOException ex) {
      throw new IllegalStateException(ex);
    }
    ledger.log("Payslip export " + month);
    return out.toByteArray();
  }
}
