#!/usr/bin/env python3
"""Prepare a private import plan from original decisions and fresh continuity evidence.

Does not contact the application, publish inventory, create approvals or apply imports.
Run against retained production evidence on Linux; only synthetic fixtures belong on Mac.
"""
import argparse
from copy import deepcopy
from pathlib import Path
import re
from uuid import UUID

from binding_review import inputs, packet, validate_decisions
from discovery_bundle import read, sha, write_new
from reconcile_workbook import BASELINE_MAPPING, CURRENT_MAPPING, workbook_columns
from revalidate_bindings import binding_context, compare_approved, reconcile_retained

SHEET = 'Текущее состояние УУТЭ'
COLUMNS = workbook_columns(BASELINE_MAPPING)
INPUT_ROLES = ('old_report', 'old_identity', 'old_packet', 'decisions', 'current_identity',
               'current_report', 'current_packet', 'revalidation', 'workbook', 'inventory', 'field_map')


def build_plan(report, current_packet, decisions, continuity, inventory, evidence, identity=None):
    if report.get('sheet') != SHEET or current_packet.get('sourceSheet') != SHEET:
        raise ValueError('Only the reviewed baseline sheet is supported')
    mapping = report.get('mappingVersion', BASELINE_MAPPING)
    columns = workbook_columns(mapping)
    if current_packet.get('mappingVersion', BASELINE_MAPPING) != mapping or (
            mapping == CURRENT_MAPPING and (report.get('primaryAddressOnly') is not True
                                            or current_packet.get('primaryAddressOnly') is not True)):
        raise ValueError('Workbook and review mapping differ')
    headers = report.get('headerReview')
    if not isinstance(headers, list) or len(headers) != len(columns) or (
            {row.get('column') for row in headers} != set(columns)) or any(
            row.get('compatible') is not True for row in headers):
        raise ValueError('Workbook headers must match the retained field map')
    if identity is None:
        raise ValueError('Current reviewed source identity is required')
    UUID(inventory['installationId'])
    for name, minimum in (('generation', 1), ('ownerEpoch', 0)):
        if type(inventory.get(name)) is not int or inventory[name] < minimum:
            raise ValueError('Published inventory pointer required')
    for name in ('contentHash', 'schemaFingerprint'):
        if not re.fullmatch('[a-f0-9]{64}', inventory.get(name, '')):
            raise ValueError('Published inventory hash required')
    rows = {r['sourceRow']: r for r in current_packet['rows']}
    states = {r['sourceRow']: r for r in continuity['rows']}
    if len(states) != len(continuity['rows']):
        raise ValueError('Duplicate continuity coordinate')
    retained = {}
    for cell in report['cells']:
        match = re.fullmatch(r'([A-Z]{1,2})([1-9][0-9]*)', cell['cell'])
        if not match or match[1] not in columns:
            raise ValueError('Cell outside the reviewed workbook layout')
        key = (int(match[2]), match[1])
        if key in retained or key[0] not in rows:
            raise ValueError('Duplicate or unknown source coordinate')
        retained[key] = {k: deepcopy(cell.get(k)) for k in ('type', 'raw', 'cached')}
    entries, deferred, targets = [], 0, set()
    for decision in sorted(decisions['decisions'], key=lambda d: d['sourceRow']):
        if decision['decision'] != 'APPROVE_BINDING':
            continue
        number = decision['sourceRow']
        state = states.get(number)
        if state is None:
            raise ValueError('Missing continuity result for original approval')
        if state['state'] == 'REVIEW_REQUIRED':
            deferred += 1
            continue
        if state['state'] != 'UNCHANGED_UNAMBIGUOUS' or state['reasons']:
            raise ValueError('Invalid continuity state')
        if state['originalRowEvidenceSha256'] != decision['rowEvidenceSha256'] or (
                state['currentRowEvidenceSha256'] != rows[number]['rowEvidenceSha256']):
            raise ValueError('Continuity row hashes changed')
        binding = deepcopy(decision['binding'])
        target = (binding['nodeId'], binding.get('schemeId'))
        if target in targets:
            raise ValueError('Multiple baseline rows target one business identity; review required')
        targets.add(target)
        context = binding_context(identity, binding)
        scheme = context.get('scheme')
        start = None if scheme is None else scheme.get('TimeStart')
        if start is not None:
            # Keep all source-local fractional digits; never round through Python datetime.
            start = start.replace(' ', 'T', 1)
        projected = {'nodeName': context['node']['Name'], 'addresses': [
            {'id': a['Id'], 'name': a['Name'], 'parentId': a['AddressId']} for a in context['addresses']],
            'device': {'name': context['device']['Name'], 'serial': context['device']['SerialNumber'],
                       'typeId': context['device']['EquipTypeId'], 'typeName': context['type']['Name']},
            'scheme': None if scheme is None else {'name': scheme['Name'], 'definitionId': scheme['SchemeId'], 'start': start}}
        cells = {column: retained.get((number, column), {'type': 'blank', 'raw': None, 'cached': None})
                 for column in columns}
        if cells['J']['raw'] not in (None, ''):
            raise ValueError('Baseline separator is not empty')
        entries.append({'sourceRow': number, 'rowEvidenceSha256': rows[number]['rowEvidenceSha256'],
                        'binding': binding, 'approval': {
                            'reviewer': decision['reviewer'], 'decidedAt': decision['decidedAtUtc'],
                            'reason': decision['reason'],
                            'originalRowEvidenceSha256': decision['rowEvidenceSha256']}, 'cells': cells,
                        'reviewedIdentity': projected})
    if not 1 <= len(entries) <= 5000:
        raise ValueError('No eligible bounded import batch')
    plan = {'installationId': inventory['installationId'], 'evidence': {
        'mappingVersion': mapping, 'sheet': SHEET, **evidence},
        'inventory': {k: inventory[k] for k in ('generation', 'ownerEpoch', 'contentHash', 'schemaFingerprint')},
        'entries': entries}
    summary = {'eligibleRows': len(entries), 'previouslyApprovedRowsNeedingReview': deferred,
               'otherRowsNotImported': len(rows) - len(entries) - deferred,
               'productionImportPerformed': False, 'newOwnerDecisionsRecorded': False,
               'nativeActivationApproved': False,
               'note': 'Private plan only. Preview, current publication and explicit import action are still required.'}
    return plan, summary


def prepare(args):
    hashes = inputs(args.old_report, args.old_identity, args.workbook, args.field_map)
    old_report, old_identity, old_packet, decisions, current_identity, current_packet, continuity = map(read, (
        args.old_report, args.old_identity, args.old_packet, args.decisions, args.current_identity,
        args.current_packet, args.revalidation))
    if packet(old_report, old_identity, hashes, old_packet['evidenceScope'])['rows'] != old_packet['rows']:
        raise ValueError('Original packet evidence changed')
    validate_decisions(old_packet, sha(args.old_packet), decisions, hashes, old_identity)
    current_report = reconcile_retained(old_report, old_identity, current_identity,
                                       sha(args.current_identity), current_packet['evidenceScope'])
    current_report['fieldMapSha256'] = hashes['fieldMap']
    current_hashes = inputs(args.current_report, args.current_identity, args.workbook, args.field_map)
    if read(args.current_report) != current_report or current_packet['inputHashes'] != current_hashes or (
            packet(current_report, current_identity, current_hashes, current_packet['evidenceScope'])['rows']
            != current_packet['rows']):
        raise ValueError('Current packet evidence changed')
    expected_hashes = {'originalPacket': sha(args.old_packet), 'originalDecisions': sha(args.decisions),
                       'originalIdentity': sha(args.old_identity), 'currentIdentity': sha(args.current_identity),
                       'workbook': sha(args.workbook), 'fieldMap': sha(args.field_map),
                       'currentPacket': sha(args.current_packet)}
    fresh = compare_approved(old_packet, current_packet, decisions, old_identity, current_identity)
    if continuity.get('revalidationVersion') != 1 or continuity.get('inputHashes') != expected_hashes or any(
            continuity.get(k) != fresh[k] for k in ('rows', 'counts', 'capabilityApproved',
                                                   'automaticImportAllowed', 'newOwnerDecisionsRecorded')):
        raise ValueError('Continuity evidence changed')
    evidence = {'workbookSha256': sha(args.workbook), 'fieldMapSha256': sha(args.field_map),
                'originalPacketSha256': sha(args.old_packet), 'decisionsSha256': sha(args.decisions),
                'currentPacketSha256': sha(args.current_packet), 'revalidationSha256': sha(args.revalidation)}
    plan, summary = build_plan(current_report, current_packet, decisions, continuity, read(args.inventory), evidence, current_identity)
    # No overwrite, even if a previous run was interrupted between the two files.
    args.output.mkdir(mode=0o700, parents=True)
    write_new(args.output / 'plan.json', plan)
    summary['planFileSha256'] = sha(args.output / 'plan.json')
    write_new(args.output / 'summary.json', summary)
    write_new(args.output / 'inputs.json', {
        'version': 'uute-baseline-inputs-v1', 'planFileSha256': summary['planFileSha256'],
        'files': {role: {'path': str(getattr(args, role).absolute()), 'sha256': sha(getattr(args, role))}
                  for role in INPUT_ROLES}})
    return summary


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('old-report', 'old-identity', 'old-packet', 'decisions', 'current-identity',
                 'current-report', 'current-packet', 'revalidation', 'workbook', 'inventory', 'output'):
        parser.add_argument('--' + name, type=Path, required=True)
    parser.add_argument('--field-map', type=Path, default=Path('docs/11-uute-sheet-field-map.md'))
    summary = prepare(parser.parse_args())
    print('Plan prepared:', summary['eligibleRows'], 'eligible rows;',
          summary['previouslyApprovedRowsNeedingReview'], 'previous approvals need review. No import performed.')


if __name__ == '__main__':
    try:
        main()
    except (ValueError, OSError, KeyError, TypeError):
        raise SystemExit('Plan rejected: evidence is incomplete, changed or incompatible; inspect inputs privately.')
