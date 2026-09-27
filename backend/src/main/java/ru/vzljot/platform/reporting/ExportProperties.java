package ru.vzljot.platform.reporting;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("app.exports")
public record ExportProperties(@NotBlank String directory, @Min(1) int retentionDays) {}
