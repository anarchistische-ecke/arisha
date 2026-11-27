#!/usr/bin/env python3
"""Build private review batches and validate explicit, hash-bound human decisions; never imports."""
import argparse
from collections import Counter
from datetime import datetime
from html import escape
from pathlib import Path
from discovery_bundle import digest, read, sha, utcnow, write_new
from reconcile_workbook import BASELINE_MAPPING, CURRENT_MAPPING
from review_exceptions import enrich


def inputs(report, identity, workbook, field_map):
    hashes = {key: sha(path) for key, path in [('reconciliation', report), ('identity', identity),
                                             ('workbook', workbook), ('fieldMap', field_map)]}
    data = read(report)
    if data.get('sourceSha256') != hashes['workbook'] or data.get('identitySha256') != hashes['identity']:
        raise ValueError('Reconciliation was made from different inputs')
    field_hash = data.get('fieldMapSha256')
    if field_hash is None:
        # Retained v2 reports predate this field; use their contemporaneous manifest.
        manifest_path = Path(report).parent / 'manifest.json'
        manifest = read(manifest_path)
        field_hash = manifest.get('docs/11-uute-sheet-field-map.md')
    if field_hash != hashes['fieldMap']:
        raise ValueError('Field map differs from reconciliation evidence; rerun reconciliation')
    return hashes


def packet(report, identity, hashes, evidence_scope):
    expanded = {**report, 'rows': [{**r, 'disposition': 'ambiguous'} if r['disposition'] == 'matched' else r for r in report['rows']]}
    exceptions = {r['sourceRow']: r for r in enrich(expanded, identity)}
    rows = []
    seen = set()
    for source in report['rows']:
        number = source['sourceRow']
        if number in seen:
            raise ValueError('Duplicate workbook coordinate')
        seen.add(number)
        row = {**source, **exceptions.get(number, {})}
        row['disposition'] = source['disposition']
        row['coordinate'] = f"{report['sheet']}!A{number}:AR{number}"
        row['reviewCategory'] = 'PROVISIONAL_MATCH' if source['disposition'] == 'matched' else row.get('reviewCategory', 'EXCLUDED')
        row['requiredDecision'] = ('Confirm exclusion or defer with reason' if source['disposition'] == 'excluded' else
                                   'Choose reviewed node/scheme identity, exclude with reason, or defer; candidate is not approval')
        row['rowEvidenceSha256'] = digest({'inputs': hashes, 'evidence': row})
        rows.append(row)
    result = {'reviewVersion': 1, 'createdAtUtc': utcnow(), 'evidenceScope': evidence_scope,
            'inputHashes': dict(hashes), 'sourceSheet': report['sheet'], 'automaticImportAllowed': False,
            'counts': dict(Counter(r['reviewCategory'] for r in rows)), 'rows': rows}
    if report.get('mappingVersion', BASELINE_MAPPING) == CURRENT_MAPPING:
        if report.get('primaryAddressOnly') is not True:
            raise ValueError('Current workbook review requires primary address and serial matching')
        result.update(mappingVersion=CURRENT_MAPPING, primaryAddressOnly=True)
    return result


def validate_decisions(packet_data, packet_hash, decisions, current_hashes, identity):
    if packet_data.get('reviewVersion') != 1 or decisions.get('decisionVersion') != 1:
        raise ValueError('Unsupported review version')
    if packet_data['inputHashes'] != current_hashes or decisions.get('packetSha256') != packet_hash:
        raise ValueError('Stale review: regenerate against current inputs')
    rows = {r['sourceRow']: r for r in packet_data['rows']}
    nodes = {r['Id']: r for r in identity['nodes']}
    schemes = {r['Id']: r for r in identity['schemes']}
    attachments = {r['Id']: r for r in identity['attachments']}
    seen = set()
    counts = Counter()
    for decision in decisions['decisions']:
        number = decision['sourceRow']
        if number in seen or number not in rows:
            raise ValueError('Duplicate or unknown decision coordinate')
        seen.add(number)
        row = rows[number]
        if decision.get('rowEvidenceSha256') != row['rowEvidenceSha256']:
            raise ValueError('Stale row evidence')
        action = decision.get('decision')
        if action not in ('APPROVE_BINDING', 'EXCLUDE', 'DEFER'):
            raise ValueError('Decision must be explicit')
        for field in ('reviewer', 'reason', 'decidedAtUtc'):
            if not isinstance(decision.get(field), str) or not decision[field].strip():
                raise ValueError('Reviewer, reason and timestamp are required')
        date = datetime.fromisoformat(decision['decidedAtUtc'].replace('Z', '+00:00'))
        if date.tzinfo is None or date > datetime.now(date.tzinfo):
            raise ValueError('Decision time requires an offset and cannot be in the future')
        binding = decision.get('binding')
        if action == 'APPROVE_BINDING':
            if not isinstance(binding, dict) or binding.get('kind') not in ('NODE', 'MEASURE_SCHEME', 'NODE_AND_SCHEME'):
                raise ValueError('Explicit binding kind required')
            node = binding.get('nodeId')
            scheme = binding.get('schemeId')
            device = binding.get('deviceId')
            link = binding.get('attachmentId')
            if any(type(v) is not int for v in (node, device, link)) or (scheme is not None and type(scheme) is not int):
                raise ValueError('Binding identities must be integer source IDs')
            if node not in row['candidateNodeIds'] or node not in nodes or device not in row['candidateDeviceIds']:
                raise ValueError('Binding must use retained candidate evidence; recollect for new candidates')
            if link not in row['candidateAttachmentIds'] or link not in attachments or (
                    attachments[link]['NodeId'], attachments[link]['EquipId']) != (node, device):
                raise ValueError('Attachment does not connect chosen device/node')
            if binding['kind'] == 'NODE':
                if scheme is not None:
                    raise ValueError('NODE binding must not imply a scheme')
            elif scheme not in row['candidateSchemeIds'] or scheme not in schemes or (
                    schemes[scheme]['NodeId'], schemes[scheme].get('NodeEquipId')) != (node, link) or schemes[scheme].get('TimeEnd') is not None:
                raise ValueError('Scheme must be active and explicitly linked to selected attachment')
            if row.get('duplicateSourceRows') and not decision.get('duplicateResolution', '').strip():
                raise ValueError('Duplicate workbook rows need explicit resolution evidence')
        elif binding is not None:
            raise ValueError('Exclude/defer must not carry a binding')
        counts[action] += 1
    return {'validatedAtUtc': utcnow(), 'packetSha256': packet_hash, 'decisionCounts': dict(counts),
            'unreviewedRows': len(rows) - len(seen), 'evidenceScope': packet_data['evidenceScope'],
            'capabilityApproved': False, 'automaticImportAllowed': False,
            'note': 'Validates evidence binding and structure, not reviewer authentication or current-production acceptance.'}


def build_outputs(output, data):
    output.mkdir(parents=True, mode=0o700)
    output.chmod(0o700)
    packet_path = output / 'packet.json'
    write_new(packet_path, data)
    templates = []
    groups = {}
    for row in data['rows']:
        groups.setdefault(row['reviewCategory'], []).append(row)
    esc = lambda value: escape(str(value), quote=True)
    html = ['<!doctype html><html lang="ru"><meta charset="utf-8"><title>Решения по УУТЭ</title>',
            '<style>body{font:15px system-ui;margin:2rem;max-width:1100px}pre{white-space:pre-wrap;overflow-wrap:anywhere}details{border:1px solid #ccc;padding:1rem;margin:1rem 0}summary{cursor:pointer}code{overflow-wrap:anywhere}</style>',
            '<h1>Решения по привязкам УУТЭ</h1>', '<p>Страница только для просмотра. Решения записываются отдельно; импорт не выполняется.</p>',
            '<p>Источник: ' + esc(data['evidenceScope']) + '</p>']
    for category, rows in sorted(groups.items()):
        html.append(f'<h2>{esc(category)} · {len(rows)}</h2>')
        for start in range(0, len(rows), 25):
            batch = rows[start:start + 25]
            name = f'{category.lower()}-{start // 25 + 1:03d}.json'
            template = {'decisionVersion': 1, 'packetSha256': sha(packet_path), 'decisions': [
                {'sourceRow': row['sourceRow'], 'rowEvidenceSha256': row['rowEvidenceSha256'],
                 'decision': None, 'reviewer': '', 'decidedAtUtc': '', 'reason': '', 'binding': None}
                for row in batch]}
            write_new(output / name, template)
            templates.append(name)
            html.append(f'<h3>Пакет {esc(name)}</h3>')
            for row in batch:
                import json
                html.append(f'<details><summary>{esc(row["coordinate"])} · {esc(row.get("rawAddress"))}</summary><pre>{esc(json.dumps(row, ensure_ascii=False, indent=2))}</pre></details>')
    html.append('</html>')
    with (output / 'review.html').open('x', encoding='utf-8') as stream:
        (output / 'review.html').chmod(0o600)
        stream.write('\n'.join(html))
    write_new(output / 'manifest.json', {'packetSha256': sha(packet_path), 'counts': data['counts'],
              'templates': templates, 'files': {p.name: sha(p) for p in sorted(output.iterdir()) if p.is_file()}, 'approved': False})


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('action', choices=['prepare', 'validate'])
    p.add_argument('--report', type=Path, required=True)
    p.add_argument('--identity', type=Path, required=True)
    p.add_argument('--workbook', type=Path, required=True)
    p.add_argument('--field-map', type=Path, default=Path('docs/11-uute-sheet-field-map.md'))
    p.add_argument('--evidence-scope', default='Historical backup 2026-08-18; workbook captured 2026-09-22; current drift unknown')
    p.add_argument('--packet', type=Path)
    p.add_argument('--decisions', type=Path)
    p.add_argument('--output', type=Path, required=True)
    args = p.parse_args()
    hashes = inputs(args.report, args.identity, args.workbook, args.field_map)
    identity = read(args.identity)
    fresh = packet(read(args.report), identity, hashes, args.evidence_scope)
    if args.action == 'prepare':
        build_outputs(args.output, fresh)
        print(f'Prepared {len(fresh["rows"])} rows. No decisions recorded.')
    else:
        if not args.packet or not args.decisions:
            raise ValueError('Packet and decisions are required')
        stored = read(args.packet)
        if stored['rows'] != fresh['rows']:
            raise ValueError('Review packet evidence was altered')
        result = validate_decisions(stored, sha(args.packet), read(args.decisions), hashes, identity)
        result['decisionsSha256'] = sha(args.decisions)
        write_new(args.output, result)
        print('Decision structure and evidence verified. Import remains disabled.')


if __name__ == '__main__':
    try:
        main()
    except (ValueError, OSError, KeyError, TypeError) as error:
        raise SystemExit('Review rejected: ' + str(error))
