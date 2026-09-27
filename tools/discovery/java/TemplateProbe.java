package com.example.report;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.TreeMap;

/** Offline probe: only the reviewed template classes are compiled with this file. */
public final class TemplateProbe {
    private static String encode(String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    public static void main(String[] args) {
        for (var entry : new TreeMap<>(ReportTemplates.buildTemplates()).entrySet()) {
            for (Scheme scheme : Scheme.values()) {
                try {
                    QueryPlan plan = entry.getValue().buildQuery(scheme);
                    System.out.println(encode(entry.getKey()) + "\t" + scheme.code + "\t"
                            + plan.columnCount + "\t" + encode(plan.sql));
                } catch (IllegalArgumentException unsupported) {
                    System.out.println(encode(entry.getKey()) + "\t" + scheme.code + "\t0\t-");
                }
            }
        }
    }
}
