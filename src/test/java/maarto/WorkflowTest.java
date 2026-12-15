package maarto;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.YearMonth;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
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
      mvc.perform(get(path)).andExpect(forwardedUrl("/index.html"));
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
      .andExpect(jsonPath("$.data.net").value(16440.0))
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
    mvc.perform(get(root+"dashboard?period=2024-06").header(auth,admin))
      .andExpect(status().isOk()).andExpect(jsonPath("$.trend[5].net").value(16440.0));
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
    mvc.perform(post(action + "reopen?version=2").header(auth, admin)).andExpect(status().isOk());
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
    mvc
      .perform(
        multipart(root + "attendance/import/confirm")
          .file(file)
          .param("digest", digest)
          .header(auth, admin)
      )
      .andExpect(status().isOk());
    assertEquals(2, months.count());
    String credentials = "{\"email\":\"emp01@maarto.com\",\"password\":\"Maarto@2026\"}";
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
