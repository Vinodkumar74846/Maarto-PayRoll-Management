package maarto;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class EmployeeLimitTest {

  @Test
  void rejectsCreatingEmployeesWhenTheFiftyAccountLimitIsReached() {
    Staff staff = mock(Staff.class);
    IdentityService identity = mock(IdentityService.class);
    when(staff.count()).thenReturn(50L);
    var office = new Office(
      staff,
      mock(Companies.class),
      mock(Accounts.class),
      mock(Departments.class),
      mock(Ledger.class),
      identity
    );
    var person = new Person(
      "EMP051",
      "Test Employee",
      "employee51@example.com",
      "Operations",
      "Associate",
      LocalDate.now(),
      "",
      "",
      "",
      "",
      "",
      "",
      BigDecimal.valueOf(18000),
      BigDecimal.valueOf(9000),
      true
    );

    ResponseStatusException error = assertThrows(
      ResponseStatusException.class,
      () -> office.save(null, new Edit(person, "Passw0rd", null))
    );

    assertEquals("You can add up to 50 employees", error.getReason());
    verifyNoInteractions(identity);
  }
}
