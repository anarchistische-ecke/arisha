#!/usr/bin/env python3
"""Read-only workbook reconciliation. Output is a private review report, never an import."""
import argparse
from collections import Counter, defaultdict
from datetime import date, datetime
import hashlib
import json
import math
from pathlib import Path
import re
import unicodedata

from primary_address import compare_building

BASELINE_MAPPING = 'uute-sheet-baseline-v1'
CURRENT_MAPPING = 'uute-sheet-google-2026-11-v2'


def workbook_columns(mapping):
    if mapping not in (BASELINE_MAPPING, CURRENT_MAPPING):
        raise ValueError('Unsupported workbook field mapping')
    count = 45 if mapping == CURRENT_MAPPING else 44
    return [chr(64 + n) if n <= 26 else 'A' + chr(64 + n - 26) for n in range(1, count + 1)]


def text(value):
    if value is None:
        return ''
    if isinstance(value, float) and value.is_integer():
        return str(int(value))
    return str(value).strip()


def normalize(value):
    return ' '.join(unicodedata.normalize('NFKC', text(value)).casefold().split())


def serial(value):
    # No punctuation removal, substring/fuzzy matching, or leading-zero removal.
    return ''.join(normalize(value).split())


def match_primary_address(out, matches, links, schemes, nodes, addresses):
    checked = []
    for device in matches:
        for link in links[device['Id']]:
            node = nodes.get(link['NodeId'])
            address = addresses.get(node['AddressId']) if node else None
            comparison = compare_building(out['rawAddress'], address['Name'], node['Name']) if address else None
            checked.append((link, comparison))
    confirmed = [link for link, comparison in checked
                 if comparison in ('EXACT_NORMALIZED', 'STREET_AND_BUILDING')]
    if not confirmed:
        reason = ('primary address has a different house number for this serial'
                  if checked and all(comparison == 'DIFFERENT_HOUSE_NUMBER' for _, comparison in checked)
                  else 'exact serial exists but its linked node does not corroborate the primary address')
        out.update(disposition='ambiguous', reasons=[reason])
        return
    attached_schemes = sorted({scheme['Id'] for link in confirmed for scheme in schemes[link['NodeId']]
                               if scheme.get('NodeEquipId') == link['Id'] and scheme.get('TimeEnd') is None})
    out.update(candidateDeviceIds=sorted({link['EquipId'] for link in confirmed}),
               candidateNodeIds=sorted({link['NodeId'] for link in confirmed}),
               candidateAttachmentIds=sorted({link['Id'] for link in confirmed}),
               candidateSchemeIds=attached_schemes)
    if len(confirmed) != 1 or len(attached_schemes) != 1:
        out.update(disposition='ambiguous',
                   reasons=['primary address and serial match but do not identify one attachment and active scheme'])
    else:
        out.update(disposition='matched',
                   reasons=['primary address and exact serial identify one attachment and active scheme'])


def candidates(rows, inventory, *, primary_address_only=False):
    by_serial=defaultdict(list)
    links=defaultdict(list)
    schemes=defaultdict(list)
    nodes={x['Id']:x for x in inventory['nodes']}
    addresses={x['Id']:x for x in inventory['addresses']}
    for device in inventory['devices']:
        if serial(device['SerialNumber']):
            by_serial[serial(device['SerialNumber'])].append(device)
    for link in inventory['attachments']:
        links[link['EquipId']].append(link)
    for scheme in inventory['schemes']:
        schemes[scheme['NodeId']].append(scheme)
    serial_rows=defaultdict(list)
    for source in rows:
        key=serial(source['values'][11])
        if key:
            serial_rows[key].append(source['sourceRow'])
    result=[]
    for row in rows:
        values=row['values']; key=serial(values[11]); matches=by_serial.get(key, []) if key else []
        out={'sourceRow':row['sourceRow'],'approved':False,'disposition':'unmatched','reasons':[],
             'rawAddress':values[5], 'rawCalculatorNumber':values[11], 'candidateDeviceIds':[d['Id'] for d in matches],
             'candidateNodeIds':sorted({a['NodeId'] for d in matches for a in links[d['Id']]}), 'candidateSchemeIds':sorted({s['Id'] for d in matches for a in links[d['Id']] for s in schemes[a['NodeId']]}),
             'candidateAttachmentIds':sorted({a['Id'] for d in matches for a in links[d['Id']]}),
             'duplicateSourceRows':sorted(serial_rows[key]) if len(serial_rows[key])>1 else []}
        if not any(text(v) for v in values):
            out.update(disposition='excluded',reasons=['blank primary range; helper area never creates entities'])
        elif not key:
            out['reasons']=['missing calculator number; address-only matching requires review']
        elif len(serial_rows[key])>1:
            out.update(disposition='duplicate',reasons=['calculator number appears in multiple workbook rows; all occurrences require review'])
            if not matches:
                out['reasons'].append('no exact normalized serial match in backup')
        elif not matches:
            out['reasons']=['no exact normalized serial match in backup']
        elif primary_address_only:
            match_primary_address(out, matches, links, schemes, nodes, addresses)
        elif len(matches)>1:
            out.update(disposition='ambiguous',reasons=['multiple devices have this normalized serial'])
        else:
            device_links=links[matches[0]['Id']]
            out['candidateSchemeIds']=sorted({s['Id'] for a in device_links for s in schemes[a['NodeId']]})
            if len(device_links)!=1:
                out.update(disposition='ambiguous',reasons=['multiple stale attachments' if device_links else 'device has no attachment'])
            elif len(out['candidateSchemeIds'])!=1:
                out.update(disposition='ambiguous',reasons=['node does not resolve to exactly one scheme; business binding required'])
            else:
                scheme=next(s for s in schemes[device_links[0]['NodeId']] if s['Id']==out['candidateSchemeIds'][0])
                if scheme.get('NodeEquipId') != device_links[0]['Id']:
                    out.update(disposition='ambiguous',reasons=['scheme is not explicitly bound to this device attachment; business binding required'])
                    result.append(out)
                    continue
                if scheme.get('TimeEnd') is not None:
                    out.update(disposition='ambiguous',reasons=['scheme has an end date; active binding requires review'])
                    result.append(out)
                    continue
                type_by_id={t['Id']:t['Name'] for t in inventory.get('types',[])}
                actual_type=type_by_id.get(matches[0].get('EquipTypeId'))
                if text(values[18]) and normalize(values[18])!=normalize(actual_type):
                    out.update(disposition='ambiguous',reasons=['workbook calculator type differs from exact source type; alias review required'])
                    result.append(out)
                    continue
                node=nodes.get(device_links[0]['NodeId'])
                if node is None or node.get('AddressId') not in addresses:
                    out.update(disposition='ambiguous',reasons=['source node or address missing; binding evidence incomplete'])
                    result.append(out)
                    continue
                address=addresses.get(node['AddressId'],{})
                label=' '.join([text(address.get('Name')),text(node['Name'])])
                aliases=[normalize(values[c]) for c in [5,6,7,10] if text(values[c])]
                if normalize(label) in aliases:
                    out.update(disposition='matched',reasons=['unique serial, single attachment/scheme, exact normalized address alias; provisional only'])
                else:
                    out.update(disposition='ambiguous',reasons=['unique serial but address not corroborated by exact normalized alias'])
        result.append(out)
    return result


def audit(source, inventory_file, output, field_map, source_context=None, *,
          primary_address_only=False, mapping=BASELINE_MAPPING):
    from openpyxl import load_workbook
    from openpyxl.utils import get_column_letter,column_index_from_string
    columns=workbook_columns(mapping)
    if mapping == CURRENT_MAPPING:
        primary_address_only=True
    formulas=load_workbook(source,read_only=True,data_only=False)
    cached=load_workbook(source,read_only=True,data_only=True)
    sheet='Текущее состояние УУТЭ'
    raw=list(formulas[sheet].iter_rows(max_col=52,values_only=False))
    values=list(cached[sheet].iter_rows(max_col=52,values_only=True))
    headers=[c.value for c in raw[0]]
    expected={}
    for line in field_map.read_text().splitlines():
        parts=line.split('|')
        if len(parts)>5 and re.fullmatch('[A-Z]{1,2}',parts[1].strip()):
            col=parts[1].strip()
            if column_index_from_string(col)<=44:
                expected[col]=parts[2].strip().strip('`')
    if mapping == CURRENT_MAPPING:
        current_headers={}
        for col,label in expected.items():
            index=column_index_from_string(col)
            current_headers[get_column_letter(index+1 if index>=24 else index)]=label
        expected=current_headers | {'D': 'З', 'Q': 'Numeric portal tally', 'X': '*(blank)*'}
    header_review=[]
    for col,want in expected.items():
        actual=headers[column_index_from_string(col)-1]
        acceptable=not text(actual) if want=='*(blank)*' else normalize(actual)==normalize(want)
        if col=='P' and re.fullmatch(r'Состояние УУТЭ на \d{2}\.\d{2}\.\d{4}',text(actual)):
            acceptable=True
        if mapping == CURRENT_MAPPING and col == 'Q':
            acceptable=type(actual) in (int,float) and math.isfinite(actual) and actual>=0 and int(actual)==actual
        header_review.append({'column':col,'expected':want,'actual':actual,'compatible':acceptable})
    rows=[]; cells=[]; helper_cells=0; formula_count=0
    for number,rawrow in enumerate(raw[1:],2):
        cachedrow=values[number-1] if number<=len(values) else (None,)*52
        rowvalues=[]
        for index,cell in enumerate(rawrow):
            value=cachedrow[index] if cell.data_type=='f' else cell.value
            if index<len(columns):
                rowvalues.append(value)
                if cell.value is not None:
                    formula_count+=cell.data_type=='f'
                    cells.append({'cell':f'{get_column_letter(index+1)}{number}','raw':cell.value,'type':cell.data_type,'cached':cachedrow[index] if cell.data_type=='f' else None,'mapped':get_column_letter(index+1) in expected and index!=9})
            elif cell.value is not None:
                helper_cells+=1
        # Retain formula-only rows even when the export has no cached value.
        rows.append({'sourceRow':number,'values':rowvalues,
                     'hasPrimaryContent':any(c.value is not None for c in rawrow[:len(columns)])})
    reconciled=candidates(rows,json.loads(inventory_file.read_text()), primary_address_only=primary_address_only)
    for row,out in zip(rows,reconciled):
        if row['hasPrimaryContent'] and out['disposition']=='excluded':
            out.update(disposition='unmatched',reasons=['primary formulas have no usable cached identity; review required'])
    report={'reconciliationVersion':2,'sourceSha256':hashlib.sha256(source.read_bytes()).hexdigest(),
            'fieldMapSha256':hashlib.sha256(field_map.read_bytes()).hexdigest(),
            'identitySha256':hashlib.sha256(inventory_file.read_bytes()).hexdigest(),'sheet':sheet,'scope':'A:AR only; J spacer; AS:AZ excluded',
            'backupDate':'2026-08-18','temporalMismatch':True,'automaticImportAllowed':False,'headerReview':header_review,
            'summary':{'rowsExamined':len(rows),'primaryContentRows':sum(r['hasPrimaryContent'] for r in rows),'populatedPrimaryCells':len(cells),'unmappedPrimaryCells':sum(not c['mapped'] for c in cells),'formulaCells':formula_count,'helperCellsExcluded':helper_cells,'dispositions':dict(Counter(r['disposition'] for r in reconciled))},
            'rows':reconciled,'cells':cells}
    if primary_address_only:
        report['primaryAddressOnly'] = True
    if mapping == CURRENT_MAPPING:
        report.update(mappingVersion=mapping, scope='A:AS retained; J spacer; AT:AZ excluded')
    if source_context is not None:
        report['sourceContext'] = source_context
        report['backupDate'] = None
        report['temporalMismatch'] = True
        for item in report['rows']:
            item['reasons'] = [reason.replace('in backup', 'in source export') for reason in item['reasons']]
    formulas.close()
    cached.close()
    output.write_text(json.dumps(report,ensure_ascii=False,indent=2,default=lambda v:v.isoformat() if isinstance(v,(datetime,date)) else str(v))+'\n')
    print(json.dumps(report['summary'],ensure_ascii=False))
    print('Incompatible headers:',[r['column'] for r in header_review if not r['compatible']])


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('source',type=Path);p.add_argument('inventory',type=Path);p.add_argument('output',type=Path)
    p.add_argument('--field-map',type=Path,default=Path('docs/11-uute-sheet-field-map.md'))
    p.add_argument('--source-context', help='Capture/source identifier for a fresh DBA identity export; never implies approval')
    p.add_argument('--primary-address-only', action='store_true', help='Match addresses from F and calculator serials from L')
    p.add_argument('--mapping', choices=(BASELINE_MAPPING, CURRENT_MAPPING), default=BASELINE_MAPPING)
    args=p.parse_args();audit(args.source,args.inventory,args.output,args.field_map,args.source_context,
                              primary_address_only=args.primary_address_only,mapping=args.mapping)
