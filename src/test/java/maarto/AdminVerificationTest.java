package maarto;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

@SpringBootTest(properties={
  "spring.datasource.url=jdbc:h2:mem:adminverification;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
  "spring.datasource.username=postgres","spring.datasource.password=",
  "app.key=integration-only-random-test-value-0000000","app.demo-data.payroll=false",
  "ADMIN_EMAIL=verification@example.test","ADMIN_PASSWORD=TestOnlyPass"
})
@ActiveProfiles("dev")
@AutoConfigureMockMvc
class AdminVerificationTest {
  @DynamicPropertySource static void verifier(DynamicPropertyRegistry properties) {
    properties.add("ADMIN_CHANGE_VERIFIER", () -> new BCryptPasswordEncoder().encode("0000000001:0123"));
  }

  @Autowired MockMvc mvc;
  @Autowired IdentityService identity;
  @Autowired ObjectMapper json;
  @Autowired Accounts accounts;

  @Test void requiresAllChecksAndRevokesOldSession() throws Exception {
    String email="verification@example.test";
    String bearer="Bearer "+identity.login(new Login(email,"TestOnlyPass")).access();
    String path="/api/v1/auth/browser/change-password";
    var account=accounts.findByEmail(email).orElseThrow();
    String token=ReflectionTestUtils.invokeMethod(identity,"issue",account,"reset",900);
    assertThrows(ResponseStatusException.class,()->identity.reset(new PasswordReset(token,"NewPassword",null,null)));
    for (var input : new PasswordChange[]{
      new PasswordChange("TestOnlyPass","NewPassword",null,null),
      new PasswordChange("TestOnlyPass","NewPassword","0000000002","0123"),
      new PasswordChange("TestOnlyPass","NewPassword","0000000001","1234"),
      new PasswordChange("incorrect","NewPassword","0000000001","0123")
    }) {
      mvc.perform(post(path).header("Authorization",bearer).header("X-Maarto","1")
        .contentType("application/json").content(json.writeValueAsBytes(input))).andExpect(status().isBadRequest());
    }
    mvc.perform(post(path).header("Authorization",bearer).header("X-Maarto","1")
      .contentType("application/json").content(json.writeValueAsBytes(
        new PasswordChange("TestOnlyPass","NewPassword","0000000001","0123")))).andExpect(status().isOk());
    assertNotNull(identity.login(new Login(email,"NewPassword")));
    assertThrows(ResponseStatusException.class,()->identity.login(new Login(email,"TestOnlyPass")));
    assertThrows(ResponseStatusException.class,()->identity.reset(new PasswordReset(token,"AnotherPass","0000000001","0123")));
  }
}
