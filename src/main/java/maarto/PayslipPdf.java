package maarto;

import com.lowagie.text.Document;
import com.lowagie.text.Font;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.pdf.*;
import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class PayslipPdf {

  private final String path;

  PayslipPdf(@Value("${app.font}") String path) {
    this.path = path;
  }

  private static String words(long n) {
    String[] small =
      "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen".split(
        " "
      );
    if (n < 20) return small[(int) n];
    if (n < 100) return (
      "- - twenty thirty forty fifty sixty seventy eighty ninety".split(" ")[(int) n / 10] +
      (n % 10 == 0 ? "" : " " + words(n % 10))
    );
    long unit = n >= 10000000 ? 10000000 : n >= 100000 ? 100000 : n >= 1000 ? 1000 : 100;
    return (
      words(n / unit) +
      " " +
      (unit == 100 ? "hundred" : unit == 1000 ? "thousand" : unit == 100000 ? "lakh" : "crore") +
      (n % unit == 0 ? "" : " " + words(n % unit))
    );
  }

  private static void cells(PdfPTable table, Font font, String... values) {
    for (String value : values) {
      var cell = new PdfPCell(new Phrase(value, font));
      cell.setPadding(5);
      cell.setBorderColor(new Color(222, 226, 225));
      if (font.isBold()) cell.setBackgroundColor(new Color(255, 242, 230));
      table.addCell(cell);
    }
  }

  byte[] render(Snapshot s) {
    try {
      var out = new ByteArrayOutputStream();
      var doc = new Document(PageSize.A4, 32, 32, 30, 30);
      PdfWriter.getInstance(doc, out);
      doc.open();
      var face = BaseFont.createFont(path, BaseFont.IDENTITY_H, BaseFont.EMBEDDED);
      if (!face.charExists(0x20B9)) throw new IllegalArgumentException();
      var body = new Font(face, 9);
      var heading = new Font(face, 9, Font.BOLD);
      var green = new Color(17, 112, 78);
      var e = s.employee();
      var a = s.attendance();
      var logo = com.lowagie.text.Image.getInstance(
        PayslipPdf.class.getResource("/static/icons/maarto-wordmark.png"));
      logo.scaleToFit(145, 40);
      doc.add(logo);
      doc.add(new Paragraph(s.settings().company() + "   " + s.settings().address(), body));
      var title = new Paragraph("PAYSLIP    /    " + a.period(), new Font(face, 14, Font.BOLD, green));
      title.setSpacingAfter(12);
      doc.add(title);
      var t = new PdfPTable(new float[] { 24, 30, 23, 23 });
      t.setWidthPercentage(100);
      cells(
        t,
        body,
        "Employee",
        e.person(),
        "Employee ID",
        e.code(),
        "Designation",
        e.designation(),
        "Joined",
        e.joined().toString(),
        "Department",
        e.department(),
        "Pay date",
        s.payDate().toString(),
        "PAN",
        e.pan(),
        "UAN",
        e.uan(),
        "PF member ID",
        e.member(),
        "Bank",
        e.bank(),
        "Account",
        e.numberText(),
        "IFSC",
        e.ifsc(),
        "Scheduled days",
        "" + a.scheduled(),
        "Present",
        "" + a.present(),
        "Paid leave",
        "" + a.paid(),
        "Sundays worked",
        "" + a.sundays(),
        "Loss of pay",
        a.loss().toString(),
        "Half days in present",
        "" + a.halves()
      );
      doc.add(t);
      var pay = new PdfPTable(new float[] { 31, 19, 31, 19 });
      pay.setWidthPercentage(100);
      pay.setSpacingBefore(14);
      cells(pay, heading, "Earnings", "Amount", "Deductions", "Amount");
      var left = s.earnings().entrySet().iterator();
      var right = s.deductions().entrySet().iterator();
      while (left.hasNext() || right.hasNext()) {
        var l = left.hasNext() ? left.next() : null;
        var r = right.hasNext() ? right.next() : null;
        cells(
          pay,
          body,
          l == null ? "" : l.getKey(),
          l == null ? "" : "₹ " + l.getValue(),
          r == null ? "" : r.getKey(),
          r == null ? "" : "₹ " + r.getValue()
        );
      }
      cells(pay, heading, "Total earnings", "₹ " + s.gross(), "Total deductions", "₹ " + s.deducted());
      doc.add(pay);
      doc.add(new Paragraph("Net payable     ₹ " + s.net(), new Font(face, 16, Font.BOLD, green)));
      int paise = s.net().remainder(BigDecimal.ONE).movePointRight(2).intValue();
      doc.add(
        new Paragraph(
          "Rupees " +
            words(s.net().longValue()) +
            (paise == 0 ? "" : " and " + words(paise) + " paise") +
            " only",
          body
        )
      );
      doc.add(
        new Paragraph(
          "\nEmployer PF (separate)   ₹ " + s.employerPf() + "     •     Daily rate   ₹ " + s.daily(),
          body
        )
      );
      doc.add(new Paragraph("\nComputer-generated payslip. No signature required.", body));
      doc.close();
      return out.toByteArray();
    } catch (Exception ex) {
      throw new org.springframework.web.server.ResponseStatusException(
        org.springframework.http.HttpStatus.INTERNAL_SERVER_ERROR,
        "PDF generation failed. Check the configured font."
      );
    }
  }
}
