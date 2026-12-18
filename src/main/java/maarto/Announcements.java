package maarto;

import static maarto.Check.*;

import jakarta.persistence.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Entity
@Table(name = "admin_announcements")
class AdminAnnouncement extends Row {

  @Column(nullable = false, length = 120)
  String title;

  @Column(nullable = false, length = 2000)
  String body;

  @Column(length = 120)
  String imageContentType;

  @Column(name = "image_data")
  byte[] imageData;
}

@Entity
@Table(
  name = "admin_announcement_recipients",
  uniqueConstraints = @UniqueConstraint(columnNames = { "announcement_id", "employee_id" })
)
class AdminAnnouncementRecipient extends Row {

  @ManyToOne(optional = false)
  @JoinColumn(name = "announcement_id", nullable = false)
  AdminAnnouncement announcement;

  @ManyToOne(optional = false)
  @JoinColumn(name = "employee_id", nullable = false)
  Employee employee;

  Instant readAt;
}

record AnnouncementDraft(
  @NotBlank @Size(max = 120) String title,
  @NotBlank @Size(max = 2000) String body,
  boolean allEmployees,
  Long employeeId,
  List<@jakarta.validation.constraints.NotNull Long> employeeIds
) {
  AnnouncementDraft(String title, String body, boolean allEmployees, Long employeeId) {
    this(title, body, allEmployees, employeeId, null);
  }
}

record AnnouncementSent(long id, int recipientCount) {}

record AnnouncementView(
  long id,
  String title,
  String body,
  Instant createdAt,
  boolean hasImage,
  Instant readAt
) {}

record AnnouncementInbox(List<AnnouncementView> items, long unreadCount) {}

record AnnouncementImage(String contentType, byte[] data) {}

record AnnouncementPushed(long accountId, String title, String body) {}

@Service
@Transactional
class AnnouncementService {

  static final long MAX_IMAGE_SIZE = 3L * 1024 * 1024;
  private final EntityManager db;
  private final ApplicationEventPublisher events;
  private final Ledger ledger;

  AnnouncementService(EntityManager db, ApplicationEventPublisher events, Ledger ledger) {
    this.db = db;
    this.events = events;
    this.ledger = ledger;
  }

  AnnouncementSent send(AnnouncementDraft draft, MultipartFile image) {
    require((draft.allEmployees() ? 1 : 0) + (draft.employeeId() == null ? 0 : 1)
        + (draft.employeeIds() == null ? 0 : 1) == 1, "Choose one recipient group");
    var ids = draft.employeeId() == null ? draft.employeeIds() : List.of(draft.employeeId());
    String query = "select e from Employee e join fetch e.account where e.deletedAt is null and e.account.enabled=true";
    if (ids != null) {
      require(!ids.isEmpty(), "Select employees");
      query += " and e.id in :ids";
    }
    var selection = db.createQuery(query + " order by e.code", Employee.class);
    if (ids != null) selection.setParameter("ids", ids);
    List<Employee> recipients = selection.getResultList();
    require(ids == null || recipients.size() == ids.size(), "Select distinct active employees");
    require(!recipients.isEmpty(), "There are no active employees to notify");

    AdminAnnouncement announcement = new AdminAnnouncement();
    announcement.title = draft.title().strip();
    announcement.body = draft.body().strip();
    if (image != null && !image.isEmpty()) {
      require(image.getSize() <= MAX_IMAGE_SIZE, "Images must be 3 MB or smaller");
      String contentType = image.getContentType();
      MediaType mediaType;
      try {
        mediaType = MediaType.parseMediaType(contentType == null ? "" : contentType);
      } catch (org.springframework.http.InvalidMediaTypeException ex) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Upload a valid image file");
      }
      require(
        "image".equalsIgnoreCase(mediaType.getType()) && !mediaType.isWildcardSubtype(),
        "Only image attachments are allowed"
      );
      try {
        announcement.imageData = image.getBytes();
      } catch (IOException ex) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Could not read the image attachment", ex);
      }
      announcement.imageContentType = mediaType.toString();
    }

    db.persist(announcement);
    db.flush();
    for (Employee employee : recipients) {
      AdminAnnouncementRecipient recipient = new AdminAnnouncementRecipient();
      recipient.announcement = announcement;
      recipient.employee = employee;
      db.persist(recipient);
      events.publishEvent(new AnnouncementPushed(employee.account.id, announcement.title, announcement.body));
    }
    ledger.log("Sent announcement " + announcement.id + " to " + recipients.size() + " employees");
    return new AnnouncementSent(announcement.id, recipients.size());
  }

  @Transactional(readOnly = true)
  AnnouncementInbox inbox() {
    long owner = current();
    List<AnnouncementView> items = db
      .createQuery(
        "select new maarto.AnnouncementView(a.id,a.title,a.body,a.createdAt," +
          "case when a.imageData is null then false else true end,r.readAt) " +
          "from AdminAnnouncementRecipient r join r.announcement a " +
          "where r.employee.account.id=:owner order by r.createdAt desc,r.id desc",
        AnnouncementView.class
      )
      .setParameter("owner", owner)
      .setMaxResults(50)
      .getResultList();
    long unread = db
      .createQuery(
        "select count(r) from AdminAnnouncementRecipient r " +
          "where r.employee.account.id=:owner and r.readAt is null",
        Long.class
      )
      .setParameter("owner", owner)
      .getSingleResult();
    return new AnnouncementInbox(items, unread);
  }

  @Transactional(readOnly = true)
  AnnouncementImage image(long announcementId) {
    AdminAnnouncementRecipient recipient = recipient(announcementId);
    AdminAnnouncement announcement = recipient.announcement;
    if (announcement.imageData == null) throw new ResponseStatusException(
      HttpStatus.NOT_FOUND,
      "This announcement has no image"
    );
    return new AnnouncementImage(announcement.imageContentType, announcement.imageData);
  }

  void markRead(long announcementId) {
    AdminAnnouncementRecipient recipient = recipient(announcementId);
    if (recipient.readAt == null) recipient.readAt = Instant.now();
  }

  private AdminAnnouncementRecipient recipient(long announcementId) {
    return db
      .createQuery(
        "select r from AdminAnnouncementRecipient r join fetch r.announcement " +
          "where r.announcement.id=:announcement and r.employee.account.id=:owner",
        AdminAnnouncementRecipient.class
      )
      .setParameter("announcement", announcementId)
      .setParameter("owner", current())
      .getResultStream()
      .findFirst()
      .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Notification not found"));
  }
}

@RestController
@Validated
@RequestMapping("/api/v1/admin/notifications")
@org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
class AdminAnnouncementApi {

  private final AnnouncementService announcements;

  AdminAnnouncementApi(AnnouncementService announcements) {
    this.announcements = announcements;
  }

  @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  AnnouncementSent send(
    @RequestPart("announcement") @Valid AnnouncementDraft draft,
    @RequestPart(value = "image", required = false) MultipartFile image
  ) {
    return announcements.send(draft, image);
  }
}

@RestController
@RequestMapping("/api/v1/notifications/inbox")
@org.springframework.security.access.prepost.PreAuthorize("hasRole('EMPLOYEE')")
class EmployeeAnnouncementApi {

  private final AnnouncementService announcements;

  EmployeeAnnouncementApi(AnnouncementService announcements) {
    this.announcements = announcements;
  }

  @GetMapping
  AnnouncementInbox inbox() {
    return announcements.inbox();
  }

  @PostMapping("/{id}/read")
  ResponseEntity<Void> markRead(@PathVariable long id) {
    announcements.markRead(id);
    return ResponseEntity.noContent().build();
  }

  @GetMapping("/{id}/image")
  ResponseEntity<byte[]> image(@PathVariable long id) {
    AnnouncementImage image = announcements.image(id);
    return ResponseEntity.ok()
      .contentType(MediaType.parseMediaType(image.contentType()))
      .cacheControl(CacheControl.noStore())
      .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
      .header("X-Content-Type-Options", "nosniff")
      .body(image.data());
  }
}
