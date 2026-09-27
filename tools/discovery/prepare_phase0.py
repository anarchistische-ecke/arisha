#!/usr/bin/env python3
"""Prepare a sanitized decision register and contract matrix from retained evidence."""
import argparse
from pathlib import Path
import subprocess
from discovery_bundle import digest, read, sha, utcnow, write_new


def prepare(root, generator, public, private):
    old = read(root / 'docs/discovery/generator-source-manifest.json')
    source_files = []
    for entry in old['files']:
        path = generator / entry['path']
        current = sha(path)
        source_files.append({'path': entry['path'], 'sha256': current,
                             'matchesEarlierReference': current == entry['sha256']})
    if not all(f['matchesEarlierReference'] for f in source_files):
        raise ValueError('Generator changed: repeat template/source audit before reusing contracts')
    commit = subprocess.check_output(['git', '-C', str(generator), 'rev-parse', 'HEAD'], text=True).strip()
    dirty = bool(subprocess.check_output(['git', '-C', str(generator), 'status', '--porcelain'], text=True).strip())
    build = []
    for name in ('build.gradle', 'settings.gradle', 'gradlew', 'gradle/wrapper/gradle-wrapper.properties', 'gradle/wrapper/gradle-wrapper.jar'):
        path = generator / name
        if path.is_file():
            build.append({'path': name, 'sha256': sha(path)})
    provenance = {'version': 1, 'capturedAtUtc': utcnow(), 'referenceSelectedBy': 'Project owner in task, 23 September 2026',
                  'reference': 'local report-generator project', 'commit': commit, 'workingTreeDirty': dirty,
                  'previousCommit': old['commit'], 'sourceFiles': source_files, 'buildInputs': build,
                  'buildExecuted': False, 'deployedBinarySha256': None, 'goldenOutputsVerified': False,
                  'contract': {'encoding': 'UTF-8 without BOM', 'lineEndings': 'CRLF',
                               'fieldSeparator': 'TAB', 'nullBlankDash': '-', 'scientificNotation': 'BigDecimal.toPlainString',
                               'filename': 'trim name; replace spaces/dots and invalid path characters with underscore; empty becomes report.txt',
                               'period': 'JDBC Date; inclusive SourceTime BETWEEN; per-template terminal-hour exclusion',
                               'ordering': 'equipment by ID; archive by SourceTime; equal SourceTime order requires golden evidence',
                               'failureIsolation': 'per equipment; exit nonzero when any item fails',
                               'runtimeEvidenceRequired': ['binary/build identity', 'JDK/JDBC versions', 'JVM timezone', 'non-secret effective config', 'raw output and source rows']}}
    mappings = read(root / 'docs/discovery/archive-mapping-candidates.json')
    plans = read(root / 'docs/discovery/report-template-audit.json')
    matrix = {'version': 1, 'createdAtUtc': utcnow(), 'scope': 'Historical evidence; no approved live mapping',
              'sourceBackupSha256': mappings['sourceBackupSha256'], 'referenceCommit': commit,
              'sourceInputs': {n: sha(root / ('docs/discovery/' + n)) for n in
                               ('archive-mapping-candidates.json', 'report-template-audit.json', 'channel-value-summary.json')},
              'timeZone': 'Europe/Moscow (owner confirmed)', 'qualityDecoding': 'DEFERRED_BY_OWNER',
              'interactivePeriod': 'inclusive start/exclusive end; normalization awaits interval review',
              'reportPeriod': provenance['contract']['period'], 'capabilityApproved': False,
              'readingMappings': [{**m, 'requiredDecision': 'Confirm channel applicability, units and interval semantics with current-source/desktop examples',
                                   'reportCombinations': [{'deviceType': p['deviceType'], 'scheme': p['scheme']}
                                                          for p in plans['plans'] if p.get('archive') == m['archive'] and p['supportedByReference']]}
                                  for m in mappings['mappings']],
              'reportCombinations': [{**p, 'currentProductionPresent': None,
                                      'goldenStatus': 'REQUIRED_IF_PRESENT' if p['supportedByReference'] else 'UNSUPPORTED',
                                      'requiredCases': ['normal-period', 'empty-period', 'start/end-boundaries', 'null-zero-dash-scientific-where-present'],
                                      'sourceEvidence': 'Pinned pure-template audit; not an executed trusted reference run'} for p in plans['plans']]}
    evidence_paths = [
        'artifacts/discovery/backup-20260922/evidence-manifest.json',
        'artifacts/discovery/backup-20260922/schema.json',
        'artifacts/discovery/mapping-20260923/evidence-manifest.json',
        'artifacts/discovery/mapping-20260923/identity.json',
        'artifacts/discovery/workbook-20260922/source.xlsx',
        'artifacts/discovery/workbook-20260923/reconciliation.json',
        'artifacts/discovery/workbook-20260923/manifest.json',
        'artifacts/discovery/coverage-20260923/manifest.json',
        'artifacts/discovery/values-20260923/manifest.json',
        'artifacts/discovery/template-audit-20260923/manifest.json',
        'docs/11-uute-sheet-field-map.md']
    evidence = []
    for path in evidence_paths:
        item = {'path': path, 'sha256': sha(root / path), 'verifiedAtUtc': utcnow(),
                'captureDate': '2026-09-22' if '20260922' in path else '2026-09-23' if '20260923' in path else None,
                'scope': 'RETAINED_HISTORICAL_EVIDENCE', 'verification': 'Current file hash; not a fresh source capture'}
        evidence.append(item)
    packages = [
        ('D01', 'Current installation, schema, API and writable-field capability matrix', 'DBA / technical owner', ['Current DBA bundle', 'Vzljot build/API documentation', 'Original DDL bytes or explicit unavailable disposition'], ['dba']),
        ('D02', 'Reviewed UUTE bindings', 'Project owner', ['Review provisional and unresolved rows against current identities'], ['workbook', 'mapping']),
        ('D03', 'Archive channels, units and interval semantics', 'Vzljot specialist / technical owner', ['Current bounded samples', 'Desktop/vendor examples', 'Explicit limited-quality acceptance while decoding deferred'], ['mapping', 'coverage', 'values']),
        ('D04', 'Workbook field ownership and normalization', 'Project owner / workbook owner', ['Approve A:AR map and AS:AZ exclusions', 'Confirm raw-value preservation and status dictionaries'], ['workbook', 'field-map']),
        ('D05', 'Staff wireframe review', 'Project owner / staff representatives', ['Review familiar registry, frozen identity and protected/editable behavior'], []),
        ('D06', 'Backup and supported restore procedure', 'DBA / infrastructure owner', ['Acknowledge retained restore and ARM-emulation limitation', 'Supported production restore evidence and recovery policy'], ['backup']),
        ('D07', 'Least-privilege account design', 'DBA / security owner', ['Intended read-account effective column rights', 'Future write allowlist and no broad delete rights'], ['dba']),
        ('D08', 'Trusted generator inputs/outputs', 'Project owner / reporting owner', ['Deployed build provenance', 'Golden runs and matching source rows', 'Device XLSX and bulk-import examples'], ['template']),
        ('D09', 'Representative sanitized fixture coverage', 'Technical owner / QA', ['Cover every approved type/scheme and ambiguity', 'Separate structural fixtures from numerical golden inputs'], ['mapping', 'coverage']),
        ('D10', 'Phase 0 acceptance record', 'Named product and technical owners', ['Named technical approver', 'Decisions D01–D09 and accepted exceptions'], [])]
    decisions = []
    for code, title, owner, missing, tags in packages:
        refs = [e['path'] for e in evidence if any(tag in e['path'] for tag in tags)]
        decisions.append({'id': code, 'requirement': title, 'ownerRole': owner,
                          'status': 'AWAITING_REVIEW' if code in ('D02', 'D04', 'D05') else 'EVIDENCE_COLLECTED' if refs else 'AWAITING_EVIDENCE',
                          'evidence': refs, 'outstanding': missing, 'acceptedBy': None, 'acceptedAtUtc': None})
    report = read(root / 'artifacts/discovery/workbook-20260923/reconciliation.json')
    register = {'registerVersion': 1, 'createdAtUtc': utcnow(), 'phase0Accepted': False,
                'statusVocabulary': ['AWAITING_EVIDENCE', 'EVIDENCE_COLLECTED', 'TECHNICALLY_VERIFIED', 'AWAITING_REVIEW', 'ACCEPTED'],
                'businessBindingReviewer': 'Project owner (this task)', 'technicalApprover': None,
                'currentProductionEvidence': 'NOT_RECEIVED', 'evidence': evidence,
                'workbookSummary': report['summary'], 'decisions': decisions}
    write_new(public / 'generator-local-reference.json', provenance)
    write_new(public / 'reading-report-decision-matrix.json', matrix)
    write_new(public / 'phase0-decision-register.json', register)
    write_new(private / 'preparation-manifest.json', {'createdAtUtc': utcnow(), 'toolSha256': sha(__file__),
              'referenceLocalPath': str(generator.resolve()), 'outputs': {p.name: sha(p) for p in sorted(public.glob('*.json'))},
              'capabilityApproved': False})
    print('Prepared register, reference provenance and decision matrix. Phase 0 remains open.')


if __name__ == '__main__':
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--root', type=Path, default=Path('.'))
    p.add_argument('--generator', type=Path, required=True)
    p.add_argument('--public-output', type=Path, required=True)
    p.add_argument('--private-output', type=Path, required=True)
    a = p.parse_args()
    prepare(a.root, a.generator, a.public_output, a.private_output)
