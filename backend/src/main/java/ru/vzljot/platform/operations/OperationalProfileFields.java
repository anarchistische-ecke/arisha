package ru.vzljot.platform.operations;

import java.util.*;

/** The editable OPS field catalogue; REF, ISSUE, CALC and workbook helpers never enter it. */
public final class OperationalProfileFields {
    private OperationalProfileFields() {}
    public static final Set<String> DICTIONARIES=Set.of("workPrinciple","operationalState","readiness","portalLoaded","communicationState","projectState");
    public static final Map<String,Integer> TEXT=Map.ofEntries(
        Map.entry("heatSupplySource",300),Map.entry("accessNotes",4000),Map.entry("keysWithTeamNotes",2000),
        Map.entry("keysOnSiteNotes",2000),Map.entry("sanitaryNotes",2000),Map.entry("lightingNotes",2000),
        Map.entry("signalQualityLabelRaw",300),Map.entry("readinessReason",2000),
        Map.entry("rsoOutputApplicationNumber",200),Map.entry("rsoInputApplicationNumber",200),Map.entry("commissioningComment",4000));
    public static final Set<String> DATES=Set.of("primaryAdmissionActDate","rsoOutputApplicationDate","rsoInputApplicationDate");
    public static final List<String> NAMES=List.of("workPrinciple","heatSupplySource","primaryAdmissionActDate","operationalState",
        "portalLoaded","accessNotes","keysWithTeamNotes","keysOnSiteNotes","sanitaryNotes","lightingNotes",
        "signalQualityLabelRaw","signalValue","communicationState","readiness","readinessReason","projectState",
        "rsoOutputApplicationNumber","rsoOutputApplicationDate","rsoInputApplicationNumber","rsoInputApplicationDate",
        "rsoInspectionDates","commissioningComment");
}
