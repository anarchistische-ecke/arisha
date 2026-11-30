package ru.vzljot.platform.reporting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

class VerificationUploadTest {
    @Test
    void readsQuotedMultilineCsvAndRejectsAmbiguousCsvStructure() throws Exception {
        String csv = "  \r\n\"Pump \"\"B\"\"\r\nport\",001,01.5.27\nUnit,0003,46508.75";
        var rows = VerificationUpload.csv(csv.getBytes(StandardCharsets.UTF_8), ',', false);
        assertThat(rows.getFirst().name()).isEqualTo("Pump \"B\"\nport");
        assertThat(rows.getFirst().serial()).isEqualTo("001");
        assertThat(rows.getFirst().row()).isEqualTo(2);
        assertThat(rows.getFirst().proposed()).isEqualTo(LocalDate.of(2027, 5, 1));
        assertThat(rows.getLast().row()).isEqualTo(4);
        assertThat(rows.getLast().proposed()).isEqualTo(LocalDate.of(1899, 12, 30).plusDays(46508));
        assertThatThrownBy(() -> VerificationUploadCsv.parse("\"unclosed,line", ',')).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> VerificationUploadCsv.parse("\"closed\"junk,a,b", ',')).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void keepsExcelZeroPaddedSerialsAndNeverEvaluatesFormulas() throws Exception {
        var output = new ByteArrayOutputStream();
        try (var workbook = new XSSFWorkbook()) {
            var sheet = workbook.createSheet();
            var date = LocalDate.of(2027, 5, 1);
            var codes = workbook.createCellStyle();
            codes.setDataFormat(workbook.createDataFormat().getFormat("000000"));
            var first = sheet.createRow(3);
            first.createCell(0).setCellValue("Unit");
            first.createCell(1).setCellValue(123);
            first.getCell(1).setCellStyle(codes);
            first.createCell(2).setCellValue(date);
            first.createCell(15, CellType.BLANK);
            var formula = sheet.createRow(5);
            formula.createCell(0).setCellValue("Formula");
            formula.createCell(1).setCellValue("ABC");
            formula.createCell(2).setCellFormula("1+1");
            workbook.write(output);
        }
        var rows = VerificationUpload.xlsx(output.toByteArray(), false);
        assertThat(rows).hasSize(2);
        assertThat(rows.getFirst().row()).isEqualTo(4);
        assertThat(rows.getFirst().serial()).isEqualTo("000123");
        assertThat(rows.getFirst().proposed()).isEqualTo(LocalDate.of(2027, 5, 1));
        assertThat(rows.getLast().reason()).isEqualTo("INVALID_CELLS");
        assertThat(VerificationPreviewService.normalize(" а В\u00A0００７")).isEqualTo("AB007");
    }
}
