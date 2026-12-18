package maarto;

import static maarto.Check.*;

import jakarta.persistence.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@Entity
@Table(name = "support_tickets")
class SupportTicket extends Row {
  @ManyToOne Employee employee;
  String category, subject, period, state;
}

@Entity
@Table(name = "support_messages")
class SupportMessage extends Row {
  @ManyToOne SupportTicket ticket;
  @ManyToOne Account author;
  boolean admin, resolution;
  String body;
}

record NewTicket(
  @NotBlank @Pattern(regexp = "Attendance|Salary|Payslip|Leave|Other") String category,
  @NotBlank @Size(max = 120) String subject,
  String period,
  @NotBlank @Size(max = 2000) String body
) {}

record TicketReply(@NotNull Long version, @NotBlank @Size(max = 2000) String body) {}
record TicketSummary(long id, long version, String code, String person, String category,
                     String subject, String period, String state, Instant updatedAt) {}
record TicketMessage(boolean admin, boolean resolution, String body, Instant createdAt) {}
record TicketDetails(TicketSummary ticket, List<TicketMessage> messages) {}

@RestController
@RequestMapping("/api/v1")
@Transactional
class SupportApi {
  private final Ledger ledger;
  private final Staff staff;

  SupportApi(Ledger ledger, Staff staff) {
    this.ledger = ledger;
    this.staff = staff;
  }

  private TicketSummary summary(SupportTicket t) {
    return new TicketSummary(t.id, t.version, t.employee.code, t.employee.person, t.category,
      t.subject, t.period, t.state, t.updatedAt);
  }

  private SupportTicket ticket(long id, boolean admin) {
    var t = ledger.db().find(SupportTicket.class, id);
    if (t == null || (!admin && t.employee.account.id != current()))
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Ticket not found");
    return t;
  }

  @GetMapping("/admin/tickets/count")
  long pending() {
    return ledger.db().createQuery("select count(t) from SupportTicket t where t.state = 'OPEN'", Long.class)
      .getSingleResult();
  }

  @GetMapping("/employee/tickets/count")
  long myOpenCount() {
    return ledger.db().createQuery(
      "select count(t) from SupportTicket t where t.state='OPEN' and t.employee.account.id=:owner", Long.class)
      .setParameter("owner", current()).getSingleResult();
  }

  @GetMapping("/employee/tickets")
  List<TicketSummary> mine() {
    return ledger.db().createQuery(
      "select t from SupportTicket t join fetch t.employee e where e.account.id=:owner order by t.updatedAt desc, t.id desc",
      SupportTicket.class).setParameter("owner", current()).getResultStream().map(this::summary).toList();
  }

  @GetMapping("/admin/tickets")
  List<TicketSummary> all() {
    return ledger.db().createQuery(
      "select t from SupportTicket t join fetch t.employee order by t.updatedAt desc, t.id desc",
      SupportTicket.class).getResultStream().map(this::summary).toList();
  }

  private TicketDetails details(SupportTicket t) {
    var messages = ledger.db().createQuery(
      "select new maarto.TicketMessage(m.admin, m.resolution, m.body, m.createdAt) " +
      "from SupportMessage m where m.ticket=:ticket order by m.id", TicketMessage.class)
      .setParameter("ticket", t).getResultList();
    return new TicketDetails(summary(t), messages);
  }

  @GetMapping("/employee/tickets/{id}")
  TicketDetails viewOwn(@PathVariable long id) {
    return details(ticket(id, false));
  }

  @GetMapping("/admin/tickets/{id}")
  TicketDetails view(@PathVariable long id) {
    return details(ticket(id, true));
  }

  @PostMapping("/employee/tickets")
  @ResponseStatus(HttpStatus.CREATED)
  TicketDetails create(@Valid @RequestBody NewTicket input) {
    var t = new SupportTicket();
    t.employee = found(staff.findByAccountId(current()));
    t.category = input.category();
    t.subject = input.subject().strip();
    if (input.period() != null && !input.period().isBlank()) t.period = period(input.period()).toString();
    t.state = "OPEN";
    ledger.db().persist(t);
    return message(t, input.body(), false, false);
  }

  @PostMapping("/employee/tickets/{id}/reply")
  TicketDetails followUp(@PathVariable long id, @Valid @RequestBody TicketReply input) {
    return reply(id, input, false, false);
  }

  @PostMapping("/admin/tickets/{id}/reply")
  TicketDetails respond(@PathVariable long id, @Valid @RequestBody TicketReply input) {
    return reply(id, input, true, false);
  }

  @PostMapping("/admin/tickets/{id}/resolve")
  TicketDetails resolve(@PathVariable long id, @Valid @RequestBody TicketReply input) {
    return reply(id, input, true, true);
  }

  private TicketDetails reply(long id, TicketReply input, boolean admin, boolean resolve) {
    var t = ticket(id, admin);
    if (t.version != input.version() || "RESOLVED".equals(t.state))
      throw new ResponseStatusException(HttpStatus.CONFLICT, "This ticket changed. Reopen it to read the latest reply.");
    if (admin) t.state = resolve ? "RESOLVED" : "IN_PROGRESS";
    t.updatedAt = Instant.now();
    return message(t, input.body(), admin, resolve);
  }

  private TicketDetails message(SupportTicket t, String body, boolean admin, boolean resolve) {
    var m = new SupportMessage();
    m.ticket = t;
    m.author = ledger.db().getReference(Account.class, current());
    m.admin = admin;
    m.resolution = resolve;
    m.body = body.strip();
    ledger.db().persist(m);
    ledger.log("Support ticket " + t.id + " " + t.state);
    ledger.db().flush();
    return details(t);
  }
}
