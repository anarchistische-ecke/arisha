package ru.vzljot.platform.common;

import java.time.Instant;
import java.util.List;

public record ApiPage<T>(
        List<T> items,
        String nextCursor,
        Long totalEstimate,
        Instant sourceUpdatedAt,
        List<Warning> warnings) {

    public record Warning(String code, String message) {}
}

