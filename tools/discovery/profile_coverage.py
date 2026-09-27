#!/usr/bin/env python3
"""Profile observed hourly continuity on the read-only restore; never approve mappings."""
import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path
from collect_mapping import TABLES, query
from investigate_intervals import sanitize_transitions


def classify(time_gap, source_gap):
    """Deltas in seconds. Missing-slot estimates apply only inside observed pairs."""
    if time_gap is None:
        return 'UNKNOWN_TIME', 0
    if time_gap <= 0:
        return 'NON_INCREASING_TIME', 0
    if time_gap == 3600:
        return ('HOURLY_SOURCE_DISCONTINUITY' if source_gap != 3600 else 'HOURLY'), 0
    if time_gap > 3600 and time_gap % 3600 == 0:
        return 'CANDIDATE_GAP', int(time_gap // 3600) - 1
    return 'NON_HOURLY_TIME', 0


def summarize(table, coverage, gaps, identity):
    devices = {d['Id']: d for d in identity['devices']}
    types = {t['Id']: t['Name'] for t in identity['types']}
    owners = {r['EquipId'] for r in coverage}
    observed_types = {devices[i]['EquipTypeId'] for i in owners if i in devices}
    counts = Counter()
    slots = 0
    gap_devices = set()
    for row in gaps:
        category, missing = classify(row['timeGapSeconds'], row['sourceGapSeconds'])
        counts[category] += row['pairs']
        slots += missing * row['pairs']
        if category == 'CANDIDATE_GAP':
            gap_devices.add(row['EquipId'])
    if sum(counts.values()) != sum(r['rows'] - 1 for r in coverage):
        raise ValueError('Pair counts must account for every row after the first per device')
    return {
        'table': table, 'rows': sum(r['rows'] for r in coverage), 'devicesWithRows': len(owners),
        'missingOwners': len(owners - devices.keys()),
        'observedRegisteredTypes': sorted(types.get(t, 'UNKNOWN_TYPE') for t in observed_types),
        'registeredDevicesOfObservedTypesWithoutRows': sum(
            d['EquipTypeId'] in observed_types and d['Id'] not in owners for d in identity['devices']),
        'pairsByCategory': dict(sorted(counts.items())), 'devicesWithCandidateGaps': len(gap_devices),
        'candidateMissingSlots': slots,
        'nullTimeRows': sum(r['nullTimeRows'] for r in coverage),
        'nullSourceTimeRows': sum(r['nullSourceTimeRows'] for r in coverage),
    }


def collect(output, identity_path, backup_manifest):
    output.mkdir(parents=True, exist_ok=True, mode=0o700)
    identity = json.loads(identity_path.read_text())
    results, summaries, fixtures = [], [], []
    for table in TABLES:
        coverage = query(f"""SELECT EquipId,COUNT_BIG(*) AS rows,
 MIN(SourceTime) AS firstSourceTime,MAX(SourceTime) AS lastSourceTime,
 MIN(Time) AS firstTime,MAX(Time) AS lastTime,
 SUM(CASE WHEN Time IS NULL THEN CAST(1 AS bigint) ELSE 0 END) AS nullTimeRows,
 SUM(CASE WHEN SourceTime IS NULL THEN CAST(1 AS bigint) ELSE 0 END) AS nullSourceTimeRows
 FROM dbo.[{table}] GROUP BY EquipId ORDER BY EquipId FOR JSON PATH,INCLUDE_NULL_VALUES;""")
        gaps = query(f"""WITH ordered AS (
 SELECT EquipId,TimeStamp,SourceTime,Time,
 ROW_NUMBER() OVER(PARTITION BY EquipId ORDER BY TimeStamp) AS position,
 LAG(Time) OVER(PARTITION BY EquipId ORDER BY TimeStamp) AS previousTime,
 LAG(SourceTime) OVER(PARTITION BY EquipId ORDER BY TimeStamp) AS previousSourceTime
 FROM dbo.[{table}]), deltas AS (
 SELECT EquipId,DATEDIFF_BIG(MILLISECOND,previousTime,Time)/1000.0 AS timeGapSeconds,
 DATEDIFF_BIG(MILLISECOND,previousSourceTime,SourceTime)/1000.0 AS sourceGapSeconds
 FROM ordered WHERE position>1)
 SELECT EquipId,timeGapSeconds,sourceGapSeconds,COUNT_BIG(*) AS pairs
 FROM deltas GROUP BY EquipId,timeGapSeconds,sourceGapSeconds
 ORDER BY EquipId,timeGapSeconds,sourceGapSeconds FOR JSON PATH,INCLUDE_NULL_VALUES;""")
        summary = summarize(table, coverage, gaps, identity)
        results.append({'table': table, 'coverage': coverage, 'gapHistogramByDevice': gaps})
        summaries.append(summary)
        if any(k != 'HOURLY' and v for k, v in summary['pairsByCategory'].items()):
            pairs = query(f"""WITH ordered AS (
 SELECT EquipId,TimeStamp,SourceTime,Time,
 LAG(TimeStamp) OVER(PARTITION BY EquipId ORDER BY TimeStamp) AS previousTimeStamp,
 LAG(Time) OVER(PARTITION BY EquipId ORDER BY TimeStamp) AS previousTime,
 LAG(SourceTime) OVER(PARTITION BY EquipId ORDER BY TimeStamp) AS previousSourceTime
 FROM dbo.[{table}])
 SELECT TOP(100) EquipId,TimeStamp,previousTimeStamp,SourceTime,previousSourceTime,Time,previousTime,
 DATEDIFF_BIG(MILLISECOND,previousTime,Time)/1000.0 AS timeGapSeconds,
 DATEDIFF_BIG(MILLISECOND,previousSourceTime,SourceTime)/1000.0 AS sourceGapSeconds
 FROM ordered WHERE previousTimeStamp IS NOT NULL AND
 (Time IS NULL OR previousTime IS NULL OR SourceTime IS NULL OR previousSourceTime IS NULL OR
 DATEDIFF_BIG(MILLISECOND,previousTime,Time)<>3600000 OR
 DATEDIFF_BIG(MILLISECOND,previousSourceTime,SourceTime)<>3600000)
 ORDER BY EquipId,TimeStamp FOR JSON PATH,INCLUDE_NULL_VALUES;""")
            results[-1]['boundedDiscontinuityExamples'] = pairs
            # Date shifting requires complete dates; null cases remain in private evidence and counts.
            complete = [p for p in pairs if all(p[k] is not None for k in
                        ('SourceTime', 'previousSourceTime', 'Time', 'previousTime'))]
            fixtures.append({'table': table, **sanitize_transitions(complete)})
        print(json.dumps(summary), flush=True)
    private = output/'device-coverage.json'
    private.write_text(json.dumps(results, ensure_ascii=False, indent=2)+'\n')
    public = {'kind': 'OBSERVED_CONTINUITY_NOT_APPROVED_INTERVALS', 'timeZone': 'Europe/Moscow',
              'sourceBackupSha256': json.loads(backup_manifest.read_text())['sha256'],
              'intervalApproved': False, 'order': 'TimeStamp (opaque ordering key, not epoch time)',
              'limits': ['Candidate missing slots assume hourly Time semantics; not verified data loss.',
                         'No missing slots estimated before first or after last observation.',
                         'Devices of observed types without rows are inventory context, not a support allowlist.',
                         'Source discontinuities include null SourceTime; inspect private evidence for meaning.'],
              'tables': summaries}
    (output/'coverage-summary.json').write_text(json.dumps(public, ensure_ascii=False, indent=2)+'\n')
    (output/'continuity-pairs.json').write_text(json.dumps(fixtures, indent=2)+'\n')
    paths = [private, output/'coverage-summary.json', output/'continuity-pairs.json', identity_path, backup_manifest]
    (output/'manifest.json').write_text(json.dumps({str(p): hashlib.sha256(p.read_bytes()).hexdigest() for p in paths}, indent=2)+'\n')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('output', type=Path)
    parser.add_argument('identity', type=Path)
    parser.add_argument('backup_manifest', type=Path)
    args = parser.parse_args()
    collect(args.output, args.identity, args.backup_manifest)
