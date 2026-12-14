package maarto;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.YearMonth;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(
  properties = {
    "spring.datasource.url=jdbc:h2:mem:demoData;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=postgres",
    "spring.datasource.password=",
    "app.key=integration-only-random-test-value-0000000",
    "app.font=${PDF_FONT:C:/Windows/Fonts/arial.ttf}",
    "app.demo-data.payroll=true",
  }
)
@ActiveProfiles("dev")
@AutoConfigureMockMvc
class DemoDataTest {

  @Autowired
  Staff staff;

  @Autowired
  Months months;

  @Autowired
  Payroll payroll;

  @Autowired
  Slips slips;

  @Autowired
  MockMvc mvc;

  @Autowired
  ObjectMapper json;

  @Autowired
  IdentityService identity;

  @Test
  void seedsEightEmployeesAndPublishedPayslipsVisibleToEmployee() throws Exception {
    assertEquals(8, staff.count());
    String[] names = { "Jai", "Vinod", "Sireesha", "Raj", "Gopi", "Lokesh", "Naveen", "Siri" };
    for (int i = 1; i <= names.length; i++) {
      Employee employee = staff.findByCode(String.format("EMP%03d", i)).orElseThrow();
      assertEquals(names[i - 1], employee.person);
      assertEquals(String.format("emp%02d@maarto.com", i), employee.account.email);
    }
    String period = YearMonth.now().minusMonths(1).toString();
    Employee jai = staff.findByCode("EMP001").orElseThrow();
    assertEquals("emp01@maarto.com", jai.account.email);
    MonthEntry month = months.findByEmployeeAndCyclePeriod(jai, period).orElseThrow();
    assertEquals(month.scheduled, month.present);

    Pay pay = payroll.findByMonthly(month).orElseThrow();
    assertEquals("PUBLISHED", pay.state);
    assertTrue(new String(slips.findByPay(pay).orElseThrow().document, java.nio.charset.StandardCharsets.US_ASCII)
      .startsWith("%PDF"));

    mvc
      .perform(
        post("/api/v1/auth/login")
          .contentType("application/json")
          .content("{\"email\":\"emp01@maarto.com\",\"password\":\"DemoMaarto!2026\"}")
      )
      .andExpect(status().isUnauthorized());
    for (int i = 2; i <= 8; i++) {
      mvc
        .perform(
          post("/api/v1/auth/login")
            .contentType("application/json")
            .content(
              "{\"email\":\"emp" +
              String.format("%02d", i) +
              "@maarto.com\",\"password\":\"Maarto@2026\"}"
            )
        )
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.role").value("EMPLOYEE"));
    }
    var session = mvc
      .perform(
        post("/api/v1/auth/login")
          .contentType("application/json")
          .content("{\"email\":\"emp01@maarto.com\",\"password\":\"Maarto@2026\"}")
      )
      .andExpect(status().isOk())
      .andReturn();
    String access = json.readTree(session.getResponse().getContentAsString()).path("access").asText();
    mvc
      .perform(
        get("/api/v1/employee/attendance")
          .param("period", period)
          .header("Authorization", "Bearer " + access)
      )
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.total").value(1));
    mvc
      .perform(
        get("/api/v1/employee/payslips")
          .param("period", period)
          .header("Authorization", "Bearer " + access)
      )
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.items[0].state").value("PUBLISHED"));
    mvc
      .perform(
        get("/api/v1/employee/payslips/" + pay.id + "/download")
          .header("Authorization", "Bearer " + access)
      )
      .andExpect(status().isOk())
      .andExpect(content().contentType("application/pdf"));

    mvc
      .perform(
        post("/api/v1/auth/login")
          .contentType("application/json")
          .content("{\"email\":\"Admin@maarto.com\",\"password\":\"Admin@2026\"}")
      )
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.role").value("ADMIN"));

    mvc
      .perform(
        post("/api/v1/auth/login")
          .contentType("application/json")
          .content("{\"email\":\"admin@maarto.test\",\"password\":\"DemoMaarto!2026\"}")
      )
      .andExpect(status().isUnauthorized());

    identity.create("legacy-admin@maarto.test", "LegacyAdmin@2025", 1);
    identity.migrateDemoAdminCredentials(
      "legacy-admin@maarto.test",
      "migrated-admin@maarto.com",
      "Migrated@2026"
    );
    mvc
      .perform(
        post("/api/v1/auth/login")
          .contentType("application/json")
          .content("{\"email\":\"migrated-admin@maarto.com\",\"password\":\"Migrated@2026\"}")
      )
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.role").value("ADMIN"));
    mvc
      .perform(
        post("/api/v1/auth/login")
          .contentType("application/json")
          .content("{\"email\":\"legacy-admin@maarto.test\",\"password\":\"LegacyAdmin@2025\"}")
      )
      .andExpect(status().isUnauthorized());
  }
}
