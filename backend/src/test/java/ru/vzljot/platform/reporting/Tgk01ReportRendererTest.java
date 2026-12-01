package ru.vzljot.platform.reporting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.time.LocalDate;
import java.util.Collections;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ru.vzljot.platform.common.Sha256;
import tools.jackson.databind.ObjectMapper;

class Tgk01ReportRendererTest {
    private static final String COMMIT = "22e9b4c80c78a8ccfb68062248d5013ed7f25823";
    private static final LocalDate FIRST_DAY = LocalDate.of(2026, 10, 1);
    private static final LocalDate LAST_DAY = LocalDate.of(2026, 10, 31);

    @Test
    void matchesBytesOfEveryPinnedSyntheticReferenceReport() throws Exception {
        var mapper = new ObjectMapper();
        var renderer = new Tgk01ReportRenderer(mapper);
        try (var manifest = getClass().getResourceAsStream("/reporting/tgk01-reference-synthetic-hashes.json")) {
            var evidence = mapper.readValue(manifest, Evidence.class);
            assertThat(evidence.sourceCommit()).isEqualTo(COMMIT);
            assertThat(evidence.source()).isEqualTo("SYNTHETIC_JDBC_RESULT_ROWS");
            assertThat(evidence.productionParityVerified()).isFalse();
            assertThat(evidence.files()).hasSize(16);
            var types = new String[]{"ВКТ-7", "СПТ941.11", "СПТ943 ТВ1+ТВ2", "СПТ944", "ТВ7", "ТСРВ-024М"};
            var settings = Map.of("report.contract", "SYNTHETIC", "header.contract.label", "Contract",
                "header.type.label", "Type", "header.scheme.label", "Scheme", "header.serial.label", "Serial");

            for (int id = 1; id <= 16; id++) {
                String type = types[(id - 1) / 3];
                int scheme = new int[]{1, 4, 5}[(id - 1) % 3];
                String filename = "Synthetic_device_" + id + ".txt";
                var expected = evidence.files().get(filename);
                assertThat(expected).isNotNull();

                var source = mock(Connection.class);
                var statement = mock(PreparedStatement.class);
                var rows = mock(ResultSet.class);
                var metadata = mock(ResultSetMetaData.class);
                when(source.prepareStatement(anyString())).thenReturn(statement);
                when(statement.executeQuery()).thenReturn(rows);
                when(rows.getMetaData()).thenReturn(metadata);
                when(metadata.getColumnCount()).thenReturn(expected.columns());
                when(rows.next()).thenReturn(true, false);
                var cells = new String[]{"01.10.2026", "1", " 1.23E+4 ", null, " ", "0", "1.2300"};
                for (int i = 1; i <= expected.columns(); i++) {
                    when(rows.getString(i)).thenReturn(i <= cells.length ? cells[i - 1] : "-");
                }

                var output = new ByteArrayOutputStream();
                var title = new Tgk01TextWriter.Title(type, "СИ-" + scheme, "FIXTURE-" + id);
                var equipment = new Tgk01ReportRenderer.Equipment(id, "Synthetic device." + id, type,
                    "SI-" + scheme, title);
                var result = renderer.render(source, COMMIT, equipment, FIRST_DAY, LAST_DAY, settings, output);

                assertThat(result).isEqualTo(new Tgk01ReportRenderer.Rendered(filename, 1));
                assertThat(Sha256.hex(output.toByteArray())).as(filename).isEqualTo(expected.sha256());
                verify(statement).setInt(1, id);
                verify(statement).setDate(2, Date.valueOf(FIRST_DAY));
                verify(statement).setDate(3, Date.valueOf(LAST_DAY));
                verify(statement).setDate(4, Date.valueOf(LAST_DAY));
                verify(rows).close();
                verify(statement).close();
            }
        }
    }

    @Test
    void refusesUnsupportedCombinationsAndMismatchedReferenceBeforeQuerying() throws Exception {
        var renderer = new Tgk01ReportRenderer(new ObjectMapper());
        var source = mock(Connection.class);
        var output = new ByteArrayOutputStream();
        var title = new Tgk01TextWriter.Title("", "", "");
        for (String scheme : new String[]{"SI-4", "SI-5"}) {
            var equipment = new Tgk01ReportRenderer.Equipment(1, "Meter", "ТСРВ-024М", scheme, title);
            assertThatThrownBy(() -> renderer.render(source, COMMIT, equipment, FIRST_DAY, LAST_DAY, Map.of(), output))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Unsupported");
        }
        var supported = new Tgk01ReportRenderer.Equipment(1, "Meter", "ТВ7", "SI-1", title);
        assertThatThrownBy(() -> renderer.render(source, "other", supported, FIRST_DAY, LAST_DAY, Map.of(), output))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("reference");
        assertThatThrownBy(() -> renderer.render(source, COMMIT, supported, LAST_DAY, FIRST_DAY, Map.of(), output))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("period");
        verifyNoInteractions(source);
        assertThat(output.size()).isZero();
    }

    @Test
    void preservesConfiguredLabelsAndReportsWithNoRows() throws Exception {
        var output = new ByteArrayOutputStream();
        var title = new Tgk01TextWriter.Title("Type\tname", "Line\r\n2", null);
        var writer = new Tgk01TextWriter(output, Map.of("report.contract", "\tP",
            "header.param17.label", " Parameter ", "report.param17", " 007 ",
            "scheme.SI-1.header", "Time\tQty", "scheme.SI-1.units", "-\tt"), "SI-1", title, 20);
        writer.finish();

        assertThat(output.toString(StandardCharsets.UTF_8)).isEqualTo(String.join("\r\n",
            "  $$$1$$$ P", "  $$$2$$$Line  2", "  $$$3$$$Type name", "  $$$4$$$",
            "  $$$11$$$", "  $$$12$$$", "  $$$13$$$", "  $$$14$$$", "  $$$15$$$", "  $$$16$$$",
            " Parameter   $$$17$$$ 007 ", "$$$data_start$$$", "Time\tQty", "-\tt", "$$$data_end$$$", ""));
        assertThatThrownBy(writer::finish).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> writer.writeRow(Collections.nCopies(20, "-"))).isInstanceOf(IllegalStateException.class);
        assertThat(Tgk01TextWriter.referenceFilename(" Name:with\\/. dots ")).isEqualTo("Name_with____dots.txt");
        assertThat(Tgk01TextWriter.referenceFilename(null)).isEqualTo("report.txt");
    }

    @Test
    void rejectsOversizedDecimalAndWrongWidthWithoutEmittingAPartialRow() throws Exception {
        var output = new ByteArrayOutputStream();
        var writer = new Tgk01TextWriter(output, Map.of(), "SI-1", new Tgk01TextWriter.Title(null, null, null), 20);
        assertThatThrownBy(() -> writer.writeRow(Collections.nCopies(19, "first")))
            .isInstanceOf(IllegalArgumentException.class);
        var oversized = new java.util.ArrayList<>(Collections.nCopies(20, "partial"));
        oversized.set(19, "1E+2147483647");
        assertThatThrownBy(() -> writer.writeRow(oversized)).isInstanceOf(IllegalArgumentException.class);
        writer.writeRow(Collections.nCopies(20, "0E+2147483647"));
        writer.finish();

        assertThat(output.toString(StandardCharsets.UTF_8)).doesNotContain("partial", "first")
            .contains("\r\n" + String.join("\t", Collections.nCopies(20, "0")) + "\r\n$$$data_end$$$");
    }

    private record Evidence(String sourceCommit, String source, boolean productionParityVerified,
            Map<String, ExpectedFile> files) {}
    private record ExpectedFile(String sha256, int columns) {}
}
