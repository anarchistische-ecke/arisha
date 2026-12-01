package ru.vzljot.platform.reporting;

import java.io.IOException;
import java.io.OutputStream;
import java.sql.Connection;
import java.sql.Date;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
final class Tgk01ReportRenderer {
    private static final String PLAN_RESOURCE = "/reporting/tgk01-reference-archive-plans.json";
    private final String referenceCommit;
    private final Map<TemplateKey, Template> templates;

    Tgk01ReportRenderer(ObjectMapper mapper) throws IOException {
        try (var input = Tgk01ReportRenderer.class.getResourceAsStream(PLAN_RESOURCE)) {
            if (input == null) throw new IOException("TGK01 reference archive plans are unavailable");
            var reference = mapper.readValue(input, Reference.class);
            referenceCommit = reference.referenceCommit();
            var indexed = new HashMap<TemplateKey, Template>();
            for (Template template : reference.plans()) {
                var key = new TemplateKey(template.deviceType(), template.scheme());
                if (indexed.putIfAbsent(key, template) != null) throw new IOException("Duplicate TGK01 archive plan");
            }
            templates = Map.copyOf(indexed);
        }
    }

    /**
     * Creates one item from the read-only source connection owned by the job.
     * The caller owns both the connection and temporary output stream.
     */
    Rendered render(Connection source, String profileReferenceCommit, Equipment equipment, LocalDate start,
            LocalDate endInclusive, Map<String, String> settings, OutputStream output) throws IOException, SQLException {
        if (!referenceCommit.equals(profileReferenceCommit)) {
            throw new IllegalArgumentException("Unavailable archive plans for the selected TGK01 reference");
        }
        var template = templates.get(new TemplateKey(equipment.deviceType(), equipment.scheme()));
        if (template == null) throw new IllegalArgumentException("Unsupported TGK01 device and scheme");
        if (start.isAfter(endInclusive)) throw new IllegalArgumentException("Reversed TGK01 report period");

        long count = 0;
        try (var statement = source.prepareStatement(template.sql())) {
            statement.setQueryTimeout(15);
            statement.setInt(1, equipment.externalId());
            statement.setDate(2, Date.valueOf(start));
            statement.setDate(3, Date.valueOf(endInclusive));
            statement.setDate(4, Date.valueOf(endInclusive));
            try (var rows = statement.executeQuery()) {
                if (rows.getMetaData().getColumnCount() != template.columnCount()) {
                    throw new SQLException("TGK01 source returned an unexpected column count");
                }
                var writer = new Tgk01TextWriter(output, settings, equipment.scheme(), equipment.title(), template.columnCount());
                var row = new ArrayList<String>(template.columnCount());
                while (rows.next()) {
                    row.clear();
                    for (int i = 1; i <= template.columnCount(); i++) row.add(rows.getString(i));
                    writer.writeRow(row);
                    count++;
                }
                writer.finish();
            }
        }
        return new Rendered(Tgk01TextWriter.referenceFilename(equipment.name()), count);
    }

    record Equipment(int externalId, String name, String deviceType, String scheme, Tgk01TextWriter.Title title) {}
    record Rendered(String referenceFilename, long rowCount) {}
    private record Reference(String referenceCommit, List<Template> plans) {}
    private record TemplateKey(String deviceType, String scheme) {}
    private record Template(String deviceType, String scheme, int columnCount, String sql) {}
}
