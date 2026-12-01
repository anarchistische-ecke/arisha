package ru.vzljot.platform.reporting;

import java.util.List;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import ru.vzljot.platform.common.ApiException;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/v1/report-profiles")
@PreAuthorize("hasAnyAuthority('reports.run','reports.schedule')")
public class ReportProfileController {

    private static final String COLUMNS =
            "id, code, display_name, version, supersedes_id,"
            + " NOT EXISTS (SELECT 1 FROM report_profile s WHERE s.supersedes_id = report_profile.id) AS is_current,"
            + " reference_commit, definition";

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public ReportProfileController(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    @GetMapping
    public ResponseEntity<List<Profile>> list() {
        List<Profile> profiles = jdbc.query(
                "SELECT " + COLUMNS + " FROM report_profile"
                + " WHERE NOT EXISTS (SELECT 1 FROM report_profile s WHERE s.supersedes_id = report_profile.id)"
                + " ORDER BY code",
                (rs, i) -> map(rs));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(profiles);
    }

    @GetMapping("/{id}")
    public ResponseEntity<Profile> get(@PathVariable UUID id) {
        List<Profile> found = jdbc.query(
                "SELECT " + COLUMNS + " FROM report_profile WHERE id = ?",
                (rs, i) -> map(rs), id);
        if (found.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "REPORT_PROFILE_NOT_FOUND", "Профиль отчёта не найден.");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(found.getFirst());
    }

    private Profile map(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Profile(
                rs.getObject("id", UUID.class),
                rs.getString("code"),
                rs.getString("display_name"),
                rs.getInt("version"),
                rs.getObject("supersedes_id", UUID.class),
                rs.getBoolean("is_current"),
                rs.getString("reference_commit"),
                mapper.readValue(rs.getString("definition"), Definition.class));
    }

    public record Profile(UUID id, String code, String displayName, int version, UUID supersedesId,
            boolean current, String referenceCommit, Definition definition) {
    }

    public record Definition(String compatibility, String encoding, boolean bom, String lineEnding,
            String delimiter, String filenameRule, String sourcePeriod, List<String> configurationKeys,
            List<Combination> combinations) {
    }

    public record Combination(String deviceType, String scheme, boolean supportedByReference,
            Integer columnCount, Integer endDateExcludedHour) {
    }
}
