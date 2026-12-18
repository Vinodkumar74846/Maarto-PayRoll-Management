package maarto;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.time.YearMonth;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.mock.web.MockPart;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;

@SpringBootTest(
  properties = {
    "spring.datasource.url=${TEST_DB:jdbc:h2:mem:pay;MODE=PostgreSQL;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=postgres",
    "spring.datasource.password=${TEST_PASSWORD:}",
    "app.key=integration-only-random-test-value-0000000",
    "app.font=${PDF_FONT:/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf}",
    "app.demo-data.payroll=false",
  }
)
@ActiveProfiles("dev")
@AutoConfigureMockMvc
class WorkflowTest {

  @Autowired
  MockMvc mvc;

  @Autowired
  ObjectMapper json;

  @Autowired
  Months months;

  @Autowired
  EmployeeRetention employeeRetention;

  @Autowired
  Days days;

  @Autowired
  org.springframework.jdbc.core.JdbcTemplate jdbc;

  String login(String username) throws Exception {
    String email = username.equals("admin")
      ? "Admin@maarto.com"
      : username.contains("@")
        ? username
        : username + "@maarto.test";
    String password = username.equals("admin") || username.startsWith("emp")
      ? (username.equals("admin") ? "Admin@2026" : "Maarto@2026")
      : "DemoMaarto!2026";
    var response = mvc
      .perform(
        post("/api/v1/auth/login")
          .with(request -> { request.setRemoteAddr("client-" + username.hashCode()); return request; })
          .contentType("application/json")
          .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}")
      )
      .andExpect(status().isOk())
      .andReturn();
    return "Bearer " + json.readTree(response.getResponse().getContentAsString()).get("access").asText();
  }

  @Test
  void browserRoutesForwardToTheAppWithoutExposingPayroll() throws Exception {
    for (String path : WebPages.PATHS)
      mvc.perform(get(path, 42)).andExpect(forwardedUrl("/index.html"));
    mvc.perform(get("/api/v1/employee/profile")).andExpect(status().isUnauthorized());
  }

  @Test
  void deploymentHealthWithoutSmtp() throws Exception {
    mvc.perform(get("/api/health"))
      .andExpect(status().isOk())
      .andExpect(content().json("{\"status\":\"UP\"}", true));
    mvc.perform(get("/api/v1/admin/employees")).andExpect(status().isUnauthorized());
    mvc.perform(post("/api/v1/auth/login").contentType("application/json").content("{}"))
      .andExpect(status().isBadRequest());
    mvc.perform(get("/actuator/health"))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.status").value("UP"));
  }

  @Test
  void ticketPrivacyAndResolution() throws Exception {
    String admin = login("admin"), owner = login("emp01@maarto.com"), other = login("emp02@maarto.com");
    String mine = "/api/v1/employee/tickets", inbox = "/api/v1/admin/tickets", auth = "Authorization";
    String input = """
      {"category":"Attendance","subject":"Missing half day","period":"2026-11","body":"Please review Nov 4."}
      """;
    mvc.perform(post(mine).header(auth, owner).contentType("application/json").content(input.replace("2026-11","2026-15")))
      .andExpect(status().isBadRequest());
    var created = mvc.perform(post(mine).header(auth, owner).contentType("application/json").content(input))
      .andExpect(status().isCreated()).andExpect(jsonPath("$.ticket.state").value("OPEN"))
      .andExpect(jsonPath("$.ticket.code").value("EMP001")).andReturn();
    String path = "/" + json.readTree(created.getResponse().getContentAsString()).path("ticket").path("id").asLong();
    mvc.perform(get(inbox + "/count").header(auth, admin)).andExpect(content().string("1"));
    mvc.perform(get(inbox).header(auth, admin)).andExpect(jsonPath("$[0].person").value("Jai"));
    mvc.perform(get(mine).header(auth, other)).andExpect(jsonPath("$.length()").value(0));
    mvc.perform(get(mine + path).header(auth, other)).andExpect(status().isNotFound());
    String response = "{\"version\":0,\"body\":\"Reviewing attendance\"}";
    mvc.perform(post(mine + path + "/reply").header(auth, other).contentType("application/json").content(response))
      .andExpect(status().isNotFound());
    mvc.perform(post(inbox + path + "/resolve").header(auth, owner).contentType("application/json").content(response))
      .andExpect(status().isForbidden());
    mvc.perform(post(inbox + path + "/reply").header(auth, admin).contentType("application/json").content(response))
      .andExpect(status().isOk()).andExpect(jsonPath("$.ticket.state").value("IN_PROGRESS"));
    mvc.perform(post(mine + path + "/reply").header(auth, owner).contentType("application/json").content(response))
      .andExpect(status().isConflict());
    mvc.perform(post(mine + path + "/reply").header(auth, owner).contentType("application/json")
        .content("{\"version\":1,\"body\":\"Thank you\"}")).andExpect(status().isOk());
    mvc.perform(post(inbox + path + "/resolve").header(auth, admin).contentType("application/json")
        .content("{\"version\":2,\"body\":\"Attendance verified\"}"))
      .andExpect(status().isOk()).andExpect(jsonPath("$.ticket.state").value("RESOLVED"));
    mvc.perform(get(inbox + "/count").header(auth, admin)).andExpect(content().string("0"));
    mvc.perform(get(mine + path).header(auth, owner))
      .andExpect(jsonPath("$.messages[3].resolution").value(true))
      .andExpect(jsonPath("$.messages[3].body").value("Attendance verified"));
    mvc.perform(post(mine + path + "/reply").header(auth, owner).contentType("application/json")
        .content("{\"version\":3,\"body\":\"test\"}")).andExpect(status().isConflict());
  }

  @Test
  void employeeRecordsCanBeArchivedRestoredAndExported() throws Exception {
    String root = "/api/v1/admin/",
      admin = login("admin"),
      employee = login("emp08@maarto.com"),
      auth = "Authorization";
    var listed = mvc.perform(get(root + "employees").header(auth, admin))
      .andExpect(status().isOk())
      .andReturn();
    long employeeCount = json.readTree(listed.getResponse().getContentAsString()).path("total").asLong();
    long id = 0;
    for (var item : json.readTree(listed.getResponse().getContentAsString()).path("items")) {
      if ("EMP008".equals(item.path("data").path("code").asText())) id = item.path("id").asLong();
    }
    assertTrue(id > 0);

    mvc.perform(get(root + "profile").header(auth, employee)).andExpect(status().isForbidden());
    mvc.perform(get(root + "profile").header(auth, admin))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.name").value("Admin"))
      .andExpect(jsonPath("$.email").value(org.hamcrest.Matchers.equalToIgnoringCase("Admin@maarto.com")))
      .andExpect(jsonPath("$.role").value("ADMIN"))
      .andExpect(jsonPath("$.hash").doesNotExist());
    mvc.perform(get(root + "employees/export").header(auth, admin))
      .andExpect(status().isOk())
      .andExpect(content().contentType("text/csv"))
      .andExpect(content().string(org.hamcrest.Matchers.containsString("EMP008")));

    mvc.perform(delete(root + "employees/" + id).header(auth, admin))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.enabled").value(false))
      .andExpect(jsonPath("$.deletedAt").isNotEmpty());
    mvc.perform(get("/api/v1/employee/profile").header(auth, employee)).andExpect(status().isUnauthorized());
    mvc.perform(get(root + "employees").header(auth, admin))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.total").value(employeeCount - 1));
    mvc.perform(get(root + "employees?state=DELETED").header(auth, admin))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.items[0].data.code").value("EMP008"));

    mvc.perform(post(root + "employees/" + id + "/restore").header(auth, admin))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.enabled").value(true))
      .andExpect(jsonPath("$.deletedAt").doesNotExist());
    String restored = login("emp08@maarto.com");
    mvc.perform(get("/api/v1/employee/profile").header(auth, restored))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.data.code").value("EMP008"));
    mvc.perform(get(root + "dashboard?period=2024-06").header(auth, admin))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.totalEmployees").value(employeeCount))
      .andExpect(jsonPath("$.salaryPaidLastMonth").isNumber());
  }

  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
  void employeeArchiveIsPermanentlyPurged(boolean manual) throws Exception {
    String root = "/api/v1/admin/",
      admin = login("admin"),
      auth = "Authorization",
      email = "retention-" + System.nanoTime() + "@example.test";
    var input = (ObjectNode) json.readTree("""
      {
        "password":"Secret123",
        "data":{
          "code":"RETENTION_TEST",
          "person":"Retention Test",
          "email":"placeholder@example.test",
          "department":"Quality",
          "designation":"Tester",
          "joined":"2024-01-01",
          "dateOfBirth":"1995-02-03",
          "pan":"",
          "uan":"",
          "member":"",
          "bank":"",
          "numberText":"",
          "ifsc":"",
          "area":"Central",
          "city":"Pune",
          "pincode":"411001",
          "state":"Maharashtra",
          "gross":18000,
          "basic":9000,
          "applicable":false
        }
      }
      """);
    ((ObjectNode) input.path("data")).put("email", email);
    var created = mvc.perform(post(root + "employees").header(auth, admin)
        .contentType("application/json").content(json.writeValueAsString(input)))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.data.dateOfBirth").value("1995-02-03"))
      .andExpect(jsonPath("$.data.area").value("Central"))
      .andExpect(jsonPath("$.data.city").value("Pune"))
      .andExpect(jsonPath("$.data.pincode").value("411001"))
      .andExpect(jsonPath("$.data.state").value("Maharashtra"))
      .andReturn();
    long id = json.readTree(created.getResponse().getContentAsString()).path("id").asLong();

    MockPart announcement = new MockPart(
      "announcement",
      json.writeValueAsBytes(new AnnouncementDraft("Retention test", "This message should expire.", false, id))
    );
    announcement.getHeaders().setContentType(MediaType.APPLICATION_JSON);
    var sent = mvc.perform(
      multipart("/api/v1/admin/notifications").part(announcement).header(auth, admin)
    )
      .andExpect(status().isOk())
      .andReturn();
    long announcementId = json.readTree(sent.getResponse().getContentAsString()).path("id").asLong();

    String permanent = root + "employees/" + id + "/permanent?confirmCode=RETENTION_TEST&version=";
    mvc.perform(delete(permanent + 0).header(auth, admin)).andExpect(status().is4xxClientError());
    var archived = mvc.perform(delete(root + "employees/" + id).header(auth, admin)).andExpect(status().isOk()).andReturn();
    long version = json.readTree(archived.getResponse().getContentAsString()).get("version").asLong();
    if (manual) {
      mvc.perform(delete(permanent + (version + 1)).header(auth, admin)).andExpect(status().is4xxClientError());
      mvc.perform(delete(permanent.replace("RETENTION_TEST", "OTHER") + version).header(auth, admin))
        .andExpect(status().is4xxClientError());
      mvc.perform(delete(permanent + version).header(auth, admin)).andExpect(status().isOk());
    } else {
      jdbc.update(
      "update employees set deleted_at=? where id=?",
      java.sql.Timestamp.from(Instant.now().atZone(java.time.ZoneOffset.UTC).minusMonths(4).toInstant()),
      id
    );
      employeeRetention.purgeExpired();
    }

    assertEquals(0, jdbc.queryForObject("select count(*) from employees where id=?", Integer.class, id));
    assertEquals(0, jdbc.queryForObject("select count(*) from users where email=?", Integer.class, email));
    assertEquals(
      0,
      jdbc.queryForObject(
        "select count(*) from admin_announcement_recipients where announcement_id=?",
        Integer.class,
        announcementId
      )
    );
    assertEquals(
      0,
      jdbc.queryForObject("select count(*) from admin_announcements where id=?", Integer.class, announcementId)
    );
    mvc.perform(get(root + "employees/" + id).header(auth, admin)).andExpect(status().isNotFound());
  }

  @Test
  void adminsCanTargetAnnouncementsAndEmployeesOnlySeeTheirOwn() throws Exception {
    String admin = login("admin"),
      employee = login("emp08@maarto.com"),
      otherEmployee = login("emp01@maarto.com"),
      auth = "Authorization",
      root = "/api/v1/admin/notifications";
    long employeeId = 0;
    for (var item : json.readTree(
      mvc.perform(get("/api/v1/admin/employees").header(auth, admin))
        .andExpect(status().isOk())
        .andReturn()
        .getResponse()
        .getContentAsString()
    ).path("items")) {
      if ("EMP008".equals(item.path("data").path("code").asText())) employeeId = item.path("id").asLong();
    }
    assertTrue(employeeId > 0);

    byte[] svg = "<svg xmlns=\"http://www.w3.org/2000/svg\"/>".getBytes(java.nio.charset.StandardCharsets.UTF_8);
    MockPart targeted = new MockPart(
      "announcement",
      json.writeValueAsBytes(new AnnouncementDraft("Schedule update", "Please review the new schedule.", false, employeeId))
    );
    targeted.getHeaders().setContentType(MediaType.APPLICATION_JSON);
    var sent = mvc.perform(
      multipart(root)
        .part(targeted)
        .file(new MockMultipartFile("image", "schedule.svg", "image/svg+xml", svg))
        .header(auth, admin)
    )
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.recipientCount").value(1))
      .andReturn();
    long notificationId = json.readTree(sent.getResponse().getContentAsString()).path("id").asLong();

    mvc.perform(get("/api/v1/notifications/inbox").header(auth, employee))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.unreadCount").value(1))
      .andExpect(jsonPath("$.items[0].title").value("Schedule update"))
      .andExpect(jsonPath("$.items[0].body").value("Please review the new schedule."))
      .andExpect(jsonPath("$.items[0].hasImage").value(true));
    mvc.perform(get("/api/v1/notifications/inbox").header(auth, otherEmployee))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.items.length()").value(0));
    mvc.perform(get("/api/v1/notifications/inbox/" + notificationId + "/image").header(auth, employee))
      .andExpect(status().isOk())
      .andExpect(content().contentType("image/svg+xml"))
      .andExpect(content().bytes(svg));
    mvc.perform(get("/api/v1/notifications/inbox/" + notificationId + "/image").header(auth, otherEmployee))
      .andExpect(status().isNotFound());
    mvc.perform(post("/api/v1/notifications/inbox/" + notificationId + "/read").header(auth, employee))
      .andExpect(status().isNoContent());
    mvc.perform(get("/api/v1/notifications/inbox").header(auth, employee))
      .andExpect(jsonPath("$.unreadCount").value(0));

    MockPart broadcast = new MockPart(
      "announcement",
      json.writeValueAsBytes(new AnnouncementDraft("Office update", "All active employees are included.", true, null))
    );
    broadcast.getHeaders().setContentType(MediaType.APPLICATION_JSON);
    int activeEmployees = json.readTree(
      mvc.perform(get("/api/v1/admin/employees/options").header(auth, admin))
        .andExpect(status().isOk())
        .andReturn()
        .getResponse()
        .getContentAsString()
    ).size();
    mvc.perform(multipart(root).part(broadcast).header(auth, admin))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.recipientCount").value(activeEmployees));
    mvc.perform(get("/api/v1/notifications/inbox").header(auth, otherEmployee))
      .andExpect(jsonPath("$.items.length()").value(1))
      .andExpect(jsonPath("$.items[0].title").value("Office update"));
    mvc.perform(multipart(root).part(broadcast).header(auth, employee))
      .andExpect(status().isForbidden());

    MockPart invalidDraft = new MockPart(
      "announcement",
      json.writeValueAsBytes(new AnnouncementDraft("Invalid attachment", "No files.", false, employeeId))
    );
    invalidDraft.getHeaders().setContentType(MediaType.APPLICATION_JSON);
    mvc.perform(
      multipart(root)
        .part(invalidDraft)
        .file(new MockMultipartFile("image", "notes.txt", "text/plain", "not an image".getBytes()))
        .header(auth, admin)
    ).andExpect(status().isUnprocessableEntity());
  }

  @Test
  void employeeCanOnlyEditOwnPersonalDetails() throws Exception {
    String path = "/api/v1/employee/profile", auth = "Authorization";
    String owner = login("emp01@maarto.com"), other = login("emp02@maarto.com"), admin = login("admin");
    var before = json.readTree(mvc.perform(get(path).header(auth, owner)).andReturn().getResponse().getContentAsString());
    var second = mvc.perform(get(path).header(auth, other)).andReturn().getResponse().getContentAsString();
    var form = json.createObjectNode().put("version", before.path("version").asLong())
      .put("dateOfBirth", "1995-06-10").put("pan", "abcde1234f").put("area", "Central")
      .put("city", "Pune").put("pincode", "411001").put("state", "Maharashtra")
      .put("id", json.readTree(second).path("id").asLong()).put("email", "other@example.test")
      .put("gross", 1).put("bank", "changed").put("password", "changed");
    mvc.perform(put(path).header(auth, admin).contentType("application/json").content(form.toString()))
      .andExpect(status().isForbidden());
    mvc.perform(put(path).header(auth, owner).contentType("application/json")
      .content(form.deepCopy().put("dateOfBirth", "2100-01-01").toString())).andExpect(status().is4xxClientError());
    mvc.perform(put(path).header(auth, owner).contentType("application/json").content(form.toString()))
      .andExpect(status().isOk()).andExpect(jsonPath("$.data.pan").value("ABCDE1234F"));
    var saved = json.readTree(mvc.perform(get(path).header(auth, owner)).andReturn().getResponse().getContentAsString());
    var expected = (ObjectNode) before.path("data");
    for (String field : new String[]{"dateOfBirth","area","city","pincode","state"}) expected.set(field, form.get(field));
    expected.put("pan", "ABCDE1234F");
    assertEquals(expected, saved.path("data"));
    mvc.perform(get(path).header(auth, other)).andExpect(content().json(second));
    mvc.perform(put(path).header(auth, owner).contentType("application/json").content(form.toString()))
      .andExpect(status().isUnprocessableEntity());
    for (String token : new String[]{owner, admin})
      mvc.perform(post("/api/v1/auth/browser/change-password").header(auth, token).header("X-Maarto","1")
        .contentType("application/json").content("{\"currentPassword\":\"wrong\",\"newPassword\":\"Example123\"}"))
        .andExpect(token.equals(owner) ? status().isForbidden() : status().isBadRequest());
  }

  @Test
  void lifecycle() throws Exception {
    String root = "/api/v1/admin/",
      user = "/api/v1/employee/",
      auth = "Authorization";
    String admin = login("admin"),
      employee = login("emp01@maarto.com");
    mvc.perform(get(root + "employees").header(auth, employee)).andExpect(status().isForbidden());
    mvc
      .perform(get("/api/v1/employee/notifications").header(auth, employee))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.supported").value(false))
      .andExpect(jsonPath("$.subscribed").value(false));
    String employee2 = login("emp02@maarto.com");
    mvc
      .perform(get(user + "profile").header(auth, employee2))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.data.person").value("Vinod"));
    var overview = mvc
      .perform(get(user + "dashboard").header(auth, employee))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.profile.data.gross").value(18000.0))
      .andExpect(jsonPath("$.months.length()").value(3))
      .andReturn();
    assertEquals(
      YearMonth.now().minusMonths(1).toString(),
      json.readTree(overview.getResponse().getContentAsString()).path("months").get(2).path("period").asText()
    );
    mvc
      .perform(get(root + "employees").header(auth, admin))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.total").value(8));
    String row = """
    {"period":"2024-06","code":"EMP001","present":24,"paid":1,"sundays":1,"unpaid":0,"halves":0}
    """;
    mvc
      .perform(
        post(root + "attendance/bulk")
          .header(auth, admin)
          .contentType("application/json")
          .content("[" + row + "," + row + "]")
      )
      .andExpect(status().isConflict());
    assertEquals(0, months.count());
    var saved = mvc
      .perform(
        post(root + "attendance/manual")
          .header(auth, admin)
          .contentType("application/json")
          .content(row)
      )
      .andExpect(status().isOk())
      .andReturn();
    mvc
      .perform(
        get("/api/v1/employee/attendance/export")
          .param("period", "2024-06")
          .header(auth, employee)
      )
      .andExpect(status().isOk())
      .andExpect(content().contentType("text/csv"))
      .andExpect(content().string(org.hamcrest.Matchers.containsString("Jai")));
    mvc
      .perform(get("/api/v1/employee/attendance/export").header(auth, admin))
      .andExpect(status().isForbidden());
    String input =
      "{\"attendanceId\":" +
      json.readTree(saved.getResponse().getContentAsString()).get("id") +
      ",\"payDate\":\"2024-06-30\"}";
    var result = mvc
      .perform(
        post(root + "payroll/calculate")
          .header(auth, admin)
          .contentType("application/json")
          .content(input)
      )
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.data.net").value(16560.0))
      .andReturn();
    long id = json.readTree(result.getResponse().getContentAsString()).get("id").asLong();
    mvc
      .perform(
        post(root + "payroll/calculate")
          .header(auth, admin)
          .contentType("application/json")
          .content(input)
      )
      .andExpect(status().isConflict());
    String action = root + "payroll/" + id + "/",
      pdf = user + "payslips/" + id + "/download";
    mvc.perform(post(action + "approve?version=0").header(auth, admin)).andExpect(status().isOk());
    mvc.perform(get(pdf).header(auth, employee)).andExpect(status().isNotFound());
    mvc.perform(post(action + "publish?version=1").header(auth, admin)).andExpect(status().isOk());
    mvc.perform(get(root + "dashboard").header(auth, admin))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.totalEmployees").value(8))
      .andExpect(jsonPath("$.salaryPaidLastMonth").isNumber())
      .andExpect(jsonPath("$.trend").doesNotExist());
    mvc.perform(get(root+"payroll?period=2024-06&q=jai&sort=net&size=1").header(auth,admin))
      .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].state").value("PUBLISHED"));
    mvc.perform(get(user+"salary?period=2024-06").header(auth,employee))
      .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1));
    var bytes = mvc
      .perform(get(pdf).header(auth, employee))
      .andExpect(status().isOk())
      .andReturn()
      .getResponse()
      .getContentAsByteArray();
    assertEquals("%PDF", new String(bytes, 0, 4));
    String other = """
    {"password":"DemoMaarto!2026","data":{"code":"B","person":"Other","email":"other@maarto.test","department":"Ops","designation":"Rep","joined":"2023-01-01","pan":"","uan":"","member":"","bank":"","numberText":"","ifsc":"","gross":100,"basic":50,"applicable":false}}
    """;
    mvc
      .perform(
        post(root + "employees")
          .header(auth, admin)
          .contentType("application/json")
          .content(other.replace("DemoMaarto!2026", "abcd"))
      )
      .andExpect(status().isUnprocessableEntity());
    var created = mvc
      .perform(
        post(root + "employees")
          .header(auth, admin)
          .contentType("application/json")
          .content(other)
      )
      .andExpect(status().isOk())
      .andReturn();
    String token = login("other");
    mvc.perform(get(pdf).header(auth, token)).andExpect(status().isNotFound());
    mvc.perform(get(user + "salary").header(auth, token)).andExpect(jsonPath("$.total").value(0));
    mvc.perform(get(user + "attendance").header(auth, token)).andExpect(jsonPath("$.total").value(0));
    mvc
      .perform(get(root + "reports/export?type=pf").header(auth, admin))
      .andExpect(status().isOk())
      .andExpect(content().string(org.hamcrest.Matchers.containsString("2160")));
    mvc
      .perform(get(root + "payslips/bulk-download?period=2024-06").header(auth, admin))
      .andExpect(status().isOk());
    String deleteJune = root + "attendance/" + json.readTree(saved.getResponse().getContentAsString()).get("id") + "?version=0";
    mvc.perform(delete(deleteJune).header(auth, admin)).andExpect(status().isConflict())
      .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("reopen")));
    mvc.perform(post(action + "reopen?version=2").header(auth, admin)).andExpect(status().isOk());
    mvc.perform(delete(deleteJune).header(auth, admin)).andExpect(status().is2xxSuccessful());
    assertEquals(1, jdbc.queryForObject("select count(*) from payroll_archive where monthly_id is null " +
      "and original_monthly_id = ? and snapshot is not null and document is not null", Integer.class,
      json.readTree(saved.getResponse().getContentAsString()).get("id").asLong()));
    var corrected = mvc.perform(post(root + "attendance/manual").header(auth, admin).contentType("application/json")
      .content(row.replace("\"present\":24", "\"present\":23"))).andExpect(status().isOk())
      .andExpect(jsonPath("$.present").value(23)).andReturn();
    mvc.perform(get(pdf).header(auth, employee)).andExpect(status().isNotFound());
    var employeeRecord = json.readTree(created.getResponse().getContentAsString());
    var update = json.createObjectNode();
    update.set("data", employeeRecord.path("data").deepCopy());
    ((ObjectNode) update.path("data")).put("email", "changed-other@maarto.test");
    update.put("password", "abcde");
    update.put("version", employeeRecord.path("version").asLong());
    mvc
      .perform(
        put(root + "employees/" + employeeRecord.path("id").asLong())
          .header(auth, admin)
          .contentType("application/json")
          .content(json.writeValueAsString(update))
      )
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.data.email").value("changed-other@maarto.test"));
    mvc.perform(get(user + "profile").header(auth, token)).andExpect(status().isUnauthorized());
    mvc
      .perform(
        post("/api/v1/auth/login")
          .contentType("application/json")
          .content("{\"email\":\"other@maarto.test\",\"password\":\"DemoMaarto!2026\"}")
      )
      .andExpect(status().isUnauthorized());
    mvc
      .perform(
        post("/api/v1/auth/login")
          .contentType("application/json")
          .content("{\"email\":\"changed-other@maarto.test\",\"password\":\"abcde\"}")
      )
      .andExpect(status().isOk());
    StringBuilder csv = new StringBuilder(AttendanceReader.HEADER + "\n");
    for (int day = 1; day <= 29; day++) {
      var date = java.time.LocalDate.of(2024, 2, day);
      csv
        .append("EMP001,")
        .append(date)
        .append(",")
        .append(date.getDayOfWeek() == java.time.DayOfWeek.SUNDAY ? "SUNDAY" : "PRESENT")
        .append("\n");
    }
    var file = new org.springframework.mock.web.MockMultipartFile(
      "file",
      "attendance.csv",
      "text/csv",
      csv.toString().getBytes()
    );
    var preview = mvc
      .perform(
        multipart(root + "attendance/import/preview")
          .file(file)
          .header(auth, admin)
      )
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.rows[0].present").value(25))
      .andExpect(jsonPath("$.rows[0].sundays").value(4))
      .andReturn();
    assertEquals(1, months.count());
    String digest = json.readTree(preview.getResponse().getContentAsString()).get("digest").asText();
    var imported = mvc
      .perform(
        multipart(root + "attendance/import/confirm")
          .file(file)
          .param("digest", digest)
          .header(auth, admin)
      )
      .andExpect(status().isOk()).andReturn();
    assertEquals(2, months.count());
    var feb = json.readTree(imported.getResponse().getContentAsString()).path("rows").get(0);
    String deleteFeb = root + "attendance/" + feb.get("id");
    mvc.perform(delete(deleteFeb + "?version=0").header(auth, employee)).andExpect(status().isForbidden());
    mvc.perform(delete(deleteFeb + "?version=1").header(auth, admin)).andExpect(status().isConflict());
    assertEquals(29, days.count());
    mvc.perform(delete(deleteFeb + "?version=0").header(auth, admin)).andExpect(status().isNoContent());
    assertEquals(0, days.count());
    assertEquals(1, months.count());
    assertFalse(months.existsById(json.readTree(saved.getResponse().getContentAsString()).get("id").asLong()));
    assertTrue(months.existsById(json.readTree(corrected.getResponse().getContentAsString()).get("id").asLong()));
    mvc.perform(delete(deleteFeb + "?version=0").header(auth, admin)).andExpect(status().isNotFound());
    String credentials = "{\"email\":\"emp01@maarto.com\",\"password\":\"Maarto@2026\"}";
    String browser = "/api/v1/auth/browser/";
    mvc.perform(post(browser + "login").header("X-Maarto", "1").contentType("application/json")
      .content(credentials.replace("Maarto@2026", "wrong"))).andExpect(status().isUnauthorized())
      .andExpect(jsonPath("$.message").value("Invalid credentials"));
    var cookie = mvc.perform(post(browser + "login").header("X-Maarto", "1").contentType("application/json")
      .content(credentials)).andExpect(status().isOk()).andExpect(jsonPath("$.refresh").doesNotExist())
      .andExpect(cookie().secure("__Host-maarto", true)).andExpect(cookie().httpOnly("__Host-maarto", true))
      .andExpect(cookie().maxAge("__Host-maarto", 604800)).andReturn().getResponse().getCookie("__Host-maarto");
    var renewed = mvc.perform(post(browser + "refresh").header("X-Maarto", "1").cookie(cookie))
      .andExpect(status().isOk()).andExpect(jsonPath("$.role").value("EMPLOYEE"))
      .andReturn().getResponse().getCookie("__Host-maarto");
    mvc.perform(post(browser + "refresh").header("X-Maarto", "1").cookie(cookie)).andExpect(status().isUnauthorized());
    mvc.perform(post(browser + "logout").header("X-Maarto", "1").cookie(renewed))
      .andExpect(status().isOk()).andExpect(cookie().maxAge("__Host-maarto", 0));
    mvc.perform(post(browser + "refresh").header("X-Maarto", "1").cookie(renewed)).andExpect(status().isUnauthorized());
    mvc.perform(get(user + "profile").header(auth, employee)).andExpect(status().isUnauthorized());
    employee = login("emp01@maarto.com");
    var session = mvc
      .perform(post("/api/v1/auth/login").contentType("application/json").content(credentials))
      .andReturn();
    String refresh =
      "{\"token\":" + json.readTree(session.getResponse().getContentAsString()).get("refresh") + "}";
    mvc
      .perform(post("/api/v1/auth/refresh").contentType("application/json").content(refresh))
      .andExpect(status().isOk());
    mvc
      .perform(post("/api/v1/auth/refresh").contentType("application/json").content(refresh))
      .andExpect(status().isUnauthorized());
    mvc.perform(get("/v3/api-docs")).andExpect(status().isOk());
    mvc.perform(get(root + "employees/options").header(auth, admin))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$[?(@.code == 'EMP001')].person").value(org.hamcrest.Matchers.hasItem("Jai")))
      .andExpect(jsonPath("$[0].email").doesNotExist());
    String november = """
      {"period":"2026-11","code":"EMP001","present":16,"paid":2,"halves":9,"sundays":3}
      """;
    for (String invalid : new String[]{
      november.replace(":16", ":8"), november.replace(":16", ":24"),
      november.replace("2026-11", "2026-02").replace(":3}", ":5}")
    }) {
      mvc.perform(post(root + "attendance/manual").header(auth, admin)
        .contentType("application/json").content(invalid)).andExpect(status().isUnprocessableEntity());
    }
    var attendance = mvc.perform(post(root + "attendance/manual").header(auth, admin)
        .contentType("application/json").content(november))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.scheduled").value(25))
      .andExpect(jsonPath("$.present").value(16))
      .andExpect(jsonPath("$.unpaid").value(7))
      .andExpect(jsonPath("$.loss").value(11.5)).andReturn();
    mvc.perform(post(root + "attendance/manual").header(auth, admin).contentType("application/json")
      .content("""
        {"period":"2026-11","code":"EMP002","present":20,"paid":0,"halves":4,"sundays":0}
        """)).andExpect(status().isOk()).andExpect(jsonPath("$.unpaid").value(5));
    mvc.perform(get(root + "attendance").header(auth, admin).param("employeeCode","EMP001")
        .param("period","2026-11")).andExpect(jsonPath("$.total").value(1))
      .andExpect(jsonPath("$.items[0].present").value(16));
    long novemberId = json.readTree(attendance.getResponse().getContentAsString()).get("id").asLong();
    var novemberPay = mvc.perform(post(root + "payroll/calculate").header(auth, admin).contentType("application/json")
      .content("""
        {"attendanceId":%d,"payDate":"2026-11-30","adjustments":{"advance":1000}}
        """.formatted(novemberId))).andExpect(status().isOk())
      .andExpect(jsonPath("$.data.daily").value(720.0))
      .andExpect(jsonPath("$.data.earnings['Sunday pay']").value(2160.0))
      .andExpect(jsonPath("$.data.deductions['Unpaid leave']").value(5040.0))
      .andExpect(jsonPath("$.data.deductions['Half-day deduction']").value(3240.0))
      .andExpect(jsonPath("$.data.deductions['Advance recovery']").value(1000.0))
      .andExpect(jsonPath("$.data.net").value(8720.0)).andReturn();
    long payId = json.readTree(novemberPay.getResponse().getContentAsString()).get("id").asLong();
    String change = root + "payroll/" + payId + "/";
    mvc.perform(post(change + "approve?version=0").header(auth, admin)).andExpect(status().isOk());
    mvc.perform(post(change + "publish?version=1").header(auth, admin)).andExpect(status().isOk());
    var slip = mvc.perform(get(user + "payslips/" + payId + "/download").header(auth, employee))
      .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
    try (var reader = new com.lowagie.text.pdf.PdfReader(slip)) {
      var resources = reader.getPageN(1).getAsDict(com.lowagie.text.pdf.PdfName.RESOURCES);
      assertNotNull(resources.getAsDict(com.lowagie.text.pdf.PdfName.XOBJECT));
      String text = new com.lowagie.text.pdf.parser.PdfTextExtractor(reader).getTextFromPage(1);
      for (String part : new String[]{"Advance recovery", "1000.00", "8720.00", "Sunday pay", "3240.00"})
        assertTrue(text.contains(part), part);
    }
    var partial = new org.springframework.mock.web.MockMultipartFile("file", "partial.csv", "text/csv",
      (AttendanceReader.HEADER + "\nEMP003,2026-11-02,HALF\nEMP003,2026-11-08,SUNDAY\n").getBytes());
    mvc.perform(multipart(root + "attendance/import/preview").file(partial).header(auth, admin))
      .andExpect(status().isOk()).andExpect(jsonPath("$.rows[0].present").value(1))
      .andExpect(jsonPath("$.rows[0].unpaid").value(24)).andExpect(jsonPath("$.rows[0].halves").value(1));
  }
}

@Testcontainers(disabledWithoutDocker = true)
class PostgresTest extends WorkflowTest {

  @Container
  static PostgreSQLContainer<?> pg = new PostgreSQLContainer<>("postgres:16-alpine");

  @DynamicPropertySource
  static void db(DynamicPropertyRegistry r) {
    r.add("spring.datasource.url", pg::getJdbcUrl);
    r.add("spring.datasource.username", pg::getUsername);
    r.add("spring.datasource.password", pg::getPassword);
  }
}
