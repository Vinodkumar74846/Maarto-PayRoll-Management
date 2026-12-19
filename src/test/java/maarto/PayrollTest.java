package maarto;

import static java.math.BigDecimal.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.ByteArrayOutputStream;
import java.time.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

class PayrollTest {

  Snapshot run(int leave, int half, int days, Basis basis, boolean pf, boolean thirty) {
    var e = new Person(
      "E",
      "Person",
      "e@example.org",
      "Sales",
      "Rep",
      LocalDate.MIN,
      "",
      "",
      "",
      "",
      "",
      "",
      valueOf(18000),
      valueOf(12000),
      pf
    );
    var s = new Settings(
      "Company",
      "",
      basis,
      valueOf(12),
      valueOf(10),
      valueOf(10000),
      valueOf(800),
      thirty,
      0
    );
    var a = new Attendance(
      1L,
      0,
      "E",
      "Person",
      "2024-06",
      days,
      25,
      25 - leave,
      1,
      0,
      leave,
      half,
      ZERO,
      ""
    );
    return new PayrollCalculationService().calculate(e, s, a, LocalDate.now(), null);
  }

  @Test
  void example() {
    var s = run(0, 0, 30, Basis.GROSS, true, false);
    assertEquals("600.00", s.daily().toString());
    assertEquals("18600.00", s.gross().toString());
    assertEquals("2160.00", s.deducted().toString());
    assertEquals("16440.00", s.net().toString());
    assertEquals("1800.00", s.employerPf().toString());
  }

  @Test
  void unpaidAndHalfOnce() {
    assertEquals("15540.00", run(1, 1, 31, Basis.GROSS, true, true).net().toString());
  }

  @Test
  void bases() {
    assertEquals("1440.00", run(0, 0, 30, Basis.BASIC_DA, true, false).deducted().toString());
    assertEquals("1200.00", run(0, 0, 30, Basis.CEILING, true, false).deducted().toString());
    assertEquals("800.00", run(0, 0, 30, Basis.FIXED, true, false).deducted().toString());
    assertEquals("0.00", run(0, 0, 30, Basis.FIXED, false, false).deducted().toString());
  }

  @Test
  void rounding() {
    var base = run(0, 0, 31, Basis.GROSS, false, false);
    var a = new Attendance(1L, 0, "E", "Person", "2026-12", 31, 27, 25, 0, 0, 2, 0, valueOf(2), "");
    var result = new PayrollCalculationService().calculate(base.employee(), base.settings(), a, LocalDate.now(), null);
    assertEquals("1200.00", result.deducted().toString());
  }

  @Test
  void octoberMonthlySalaryAndPfOverride() {
    var s = run(0, 0, 31, Basis.GROSS, true, false).settings();
    var e = new Person("E", "Person", "e@example.org", "Sales", "Rep", LocalDate.MIN,
      "", "", "", "", "", "", valueOf(25000), valueOf(12000), true);
    var engine = new PayrollCalculationService();
    var date = LocalDate.of(2026, 10, 31);
    var full = new Attendance(1L, 0, "E", "Person", "2026-10", 31, 27, 27, 0, 0, 0, 0, ZERO, "");
    var example = new Attendance(1L, 0, "E", "Person", "2026-10", 31, 27, 26, 4, 0, 1, 0, ONE, "");
    assertEquals("25000.00", engine.calculate(e, s, full, date, null, false).net().toString());
    var result = engine.calculate(e, s, example, date, null, false);
    assertEquals("833.33", result.daily().toString());
    assertEquals("3333.33", result.earnings().get("Sunday pay").toString());
    assertEquals("833.33", result.deductions().get("Unpaid leave").toString());
    assertEquals("27500.00", result.net().toString());
    assertEquals("24500.00", engine.calculate(e, s, example, date, null, true).net().toString());
    assertEquals("24500.00", engine.calculate(e, s, example, date, null).net().toString());
  }

  @Test
  void leap() {
    Staff staff = mock(Staff.class);
    Employee e = new Employee();
    e.joined = LocalDate.of(2020, 1, 1);
    when(staff.findByCode("A")).thenReturn(java.util.Optional.of(e));
    assertEquals(
      new Schedule(29, 25, 4),
      new AttendanceService(staff, null, null, null, null, null, null).schedule(
        "A",
        "2024-02"
      )
    );
  }

  @Test
  void excel() throws Exception {
    try (var book = new XSSFWorkbook()) {
      var sheet = book.createSheet();
      int i = 0;
      for (String text : new String[] { AttendanceReader.HEADER, "EMP001,2024-06-02,SUNDAY" }) {
        var row = sheet.createRow(i++);
        int j = 0;
        for (String cell : text.split(",")) row.createCell(j++).setCellValue(cell);
      }
      var bytes = new ByteArrayOutputStream();
      book.write(bytes);
      assertEquals(
        "SUNDAY",
        new AttendanceReader()
          .read(new MockMultipartFile("file", "a.xlsx", "", bytes.toByteArray()))
          .getFirst()
          .getLast()
      );
    }
  }
}
