#!/usr/bin/env python3
"""Recheck retained owner decisions against new identities; never rewrites approvals or imports."""
import argparse
from copy import deepcopy
from collections import Counter
from pathlib import Path
import re

from binding_review import inputs, packet, validate_decisions
from discovery_bundle import digest, identity_errors, read, sha, utcnow, write_new
from reconcile_workbook import BASELINE_MAPPING, CURRENT_MAPPING, candidates, workbook_columns


def replay_rows(report, identity):
    """Reuse the hashed workbook cell export without moving or decoding the source workbook."""
    if report.get('reconciliationVersion') != 2:
        raise ValueError('Unsupported retained reconciliation')
    mapping = report.get('mappingVersion', BASELINE_MAPPING)
    columns = workbook_columns(mapping)
    if mapping == CURRENT_MAPPING and report.get('primaryAddressOnly') is not True:
        raise ValueError('Current workbook layout requires primary address and serial matching')
    source_rows = [row['sourceRow'] for row in report['rows']]
    if any(type(row) is not int or row < 2 for row in source_rows) or len(set(source_rows)) != len(source_rows):
        raise ValueError('Duplicate or invalid workbook row')
    values = {row: [None] * len(columns) for row in source_rows}
    offsets = {col: index for index, col in enumerate(columns)}
    seen = set()
    for cell in report['cells']:
        match = re.fullmatch(r'([A-Z]{1,2})([1-9][0-9]*)', cell['cell'])
        if not match or cell['cell'] in seen:
            raise ValueError('Duplicate or invalid workbook cell')
        seen.add(cell['cell'])
        column = offsets.get(match[1])
        row = int(match[2])
        if column is None or row not in values:
            raise ValueError('Cell outside retained primary rows')
        values[row][column] = cell.get('cached') if cell.get('type') == 'f' else cell['raw']
    result = candidates([{'sourceRow': row, 'values': values[row]} for row in source_rows], identity,
                        primary_address_only=report.get('primaryAddressOnly') is True)
    content_rows = {int(re.search(r'[0-9]+$', cell).group()) for cell in seen}
    for row in result:
        if row['sourceRow'] in content_rows and row['disposition'] == 'excluded':
            row.update(disposition='unmatched', reasons=['primary formulas have no usable cached identity; review required'])
        if report.get('sourceContext') is not None:
            row['reasons'] = [reason.replace('in backup', 'in source export') for reason in row['reasons']]
    return result


def reconcile_retained(report, old_identity, current_identity, current_identity_hash, source_context):
    for identity in (old_identity, current_identity):
        if identity_errors(identity):
            raise ValueError('Incomplete or inconsistent identity evidence')
    if replay_rows(report, old_identity) != report['rows']:
        raise ValueError('Retained cells do not reproduce the old reconciliation; rebuild from workbook')
    result = deepcopy(report)
    result['rows'] = replay_rows(report, current_identity)
    result['summary']['dispositions'] = dict(Counter(row['disposition'] for row in result['rows']))
    result['identitySha256'] = current_identity_hash
    result['sourceContext'] = source_context
    result['backupDate'] = None
    result['temporalMismatch'] = True
    result['automaticImportAllowed'] = False
    result['replayedFromRetainedCells'] = True
    return result


def binding_context(identity, binding):
    """Include selected objects and address ancestors, not just displayed candidate IDs."""
    indexes = {section: {row['Id']: row for row in identity[section]} for section in
               ('devices', 'types', 'attachments', 'nodes', 'addresses', 'schemes', 'schemeCatalog')}
    device = indexes['devices'][binding['deviceId']]
    node = indexes['nodes'][binding['nodeId']]
    result = {'device': device, 'type': indexes['types'][device['EquipTypeId']], 'node': node,
              'attachment': indexes['attachments'][binding['attachmentId']], 'addresses': []}
    seen = set()
    address = node['AddressId']
    while address is not None:
        if address in seen:
            raise ValueError('Address ancestry cycle')
        seen.add(address)
        row = indexes['addresses'][address]
        result['addresses'].append(row)
        address = row['AddressId']
    if binding.get('schemeId') is not None:
        result['scheme'] = indexes['schemes'][binding['schemeId']]
        result['schemeCatalog'] = indexes['schemeCatalog'][result['scheme']['SchemeId']]
    return result


def compare_approved(old_packet, current_packet, decisions, old_identity, current_identity):
    old_rows = {row['sourceRow']: row for row in old_packet['rows']}
    new_rows = {row['sourceRow']: row for row in current_packet['rows']}
    results = []
    for decision in decisions['decisions']:
        if decision['decision'] != 'APPROVE_BINDING':
            continue
        number = decision['sourceRow']
        old = {key: value for key, value in old_rows[number].items() if key != 'rowEvidenceSha256'}
        new = {key: value for key, value in new_rows.get(number, {}).items() if key != 'rowEvidenceSha256'}
        reasons = []
        if old != new:
            reasons.append('ROW_OR_CANDIDATE_EVIDENCE_CHANGED')
        if new.get('reviewCategory') != 'PROVISIONAL_MATCH':
            reasons.append('CURRENT_MATCH_IS_NOT_UNAMBIGUOUS')
        try:
            before = binding_context(old_identity, decision['binding'])
            after = binding_context(current_identity, decision['binding'])
            if before != after:
                reasons.append('BOUND_SOURCE_CONTEXT_CHANGED')
            probe = {'decisionVersion': 1, 'packetSha256': digest(current_packet), 'decisions': [
                {**decision, 'rowEvidenceSha256': new_rows[number]['rowEvidenceSha256']}]}
            # Structural validation in memory; no new approval file or timestamp is generated.
            validate_decisions(current_packet, digest(current_packet), probe, current_packet['inputHashes'], current_identity)
        except (ValueError, KeyError, TypeError):
            reasons.append('CURRENT_BINDING_INVALID')
        results.append({'sourceRow': number,
                        'state': 'REVIEW_REQUIRED' if reasons else 'UNCHANGED_UNAMBIGUOUS',
                        'reasons': reasons, 'originalRowEvidenceSha256': decision['rowEvidenceSha256'],
                        'currentRowEvidenceSha256': new_rows.get(number, {}).get('rowEvidenceSha256')})
    return {'revalidationVersion': 1, 'checkedAtUtc': utcnow(), 'rows': results,
            'counts': dict(Counter(row['state'] for row in results)),
            'capabilityApproved': False, 'automaticImportAllowed': False,
            'newOwnerDecisionsRecorded': False,
            'note': 'Continuity evidence for original decisions; unchanged matches are not an import or phase acceptance.'}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('old-report', 'old-identity', 'old-packet', 'decisions', 'current-identity', 'workbook', 'output'):
        parser.add_argument('--' + name, type=Path, required=True)
    parser.add_argument('--field-map', type=Path, default=Path('docs/11-uute-sheet-field-map.md'))
    parser.add_argument('--source-context', required=True)
    args = parser.parse_args()
    old_hashes = inputs(args.old_report, args.old_identity, args.workbook, args.field_map)
    old_report, old_identity, current_identity = map(read, (args.old_report, args.old_identity, args.current_identity))
    old_packet, decisions = map(read, (args.old_packet, args.decisions))
    fresh_old = packet(old_report, old_identity, old_hashes, old_packet['evidenceScope'])
    if fresh_old['rows'] != old_packet['rows']:
        raise ValueError('Original packet evidence changed')
    validate_decisions(old_packet, sha(args.old_packet), decisions, old_hashes, old_identity)
    current_report = reconcile_retained(old_report, old_identity, current_identity,
                                       sha(args.current_identity), args.source_context)
    current_report['fieldMapSha256'] = old_hashes['fieldMap']
    args.output.mkdir(parents=True, mode=0o700)
    args.output.chmod(0o700)
    report_path = args.output / 'reconciliation.json'
    write_new(report_path, current_report)
    hashes = inputs(report_path, args.current_identity, args.workbook, args.field_map)
    current_packet = packet(current_report, current_identity, hashes, args.source_context)
    write_new(args.output / 'packet.json', current_packet)
    result = compare_approved(old_packet, current_packet, decisions, old_identity, current_identity)
    result['inputHashes'] = {'originalPacket': sha(args.old_packet), 'originalDecisions': sha(args.decisions),
                             'originalIdentity': sha(args.old_identity), 'currentIdentity': sha(args.current_identity),
                             'workbook': sha(args.workbook), 'fieldMap': sha(args.field_map),
                             'currentPacket': sha(args.output / 'packet.json')}
    write_new(args.output / 'revalidation.json', result)
    print('Original approvals rechecked:', result['counts'], 'No import or new owner decisions.')


if __name__ == '__main__':
    try:
        main()
    except (ValueError, OSError, KeyError, TypeError) as failure:
        raise SystemExit('Revalidation rejected: ' + str(failure))
