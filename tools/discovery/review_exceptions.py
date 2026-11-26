#!/usr/bin/env python3
"""Create a private, read-only exception review page. Never modifies classifications or bindings."""
import argparse
from collections import Counter
from html import escape
import json
from pathlib import Path
import re
from reconcile_workbook import normalize, text


def punctuation_key(value):
    return ' '.join(re.sub(r'[^\w]+',' ',normalize(value)).split())


def type_category(sheet_type, source_type):
    if normalize(sheet_type)==normalize(source_type):
        return 'EXACT_TYPE'
    if normalize(sheet_type).replace('-','')==normalize(source_type).replace('-',''):
        return 'TYPE_HYPHEN_ONLY'
    return 'TYPE_SPECIFICITY_REVIEW'


def enrich(report, inventory):
    devices={d['Id']:d for d in inventory['devices']}
    types={t['Id']:t['Name'] for t in inventory['types']}
    nodes={n['Id']:n for n in inventory['nodes']}
    schemes={s['Id']:s for s in inventory.get('schemes',[])}
    addresses={a['Id']:a for a in inventory['addresses']}
    cells={c['cell']:c for c in report['cells']}
    def cell(column,row):
        c=cells.get(f'{column}{row}',{})
        return c.get('cached') if c.get('type')=='f' else c.get('raw')
    output=[]
    alias_columns = ('F',) if report.get('primaryAddressOnly') is True else ('F','G','H','K')
    for row in report['rows']:
        if row['disposition'] in ('excluded','matched'):
            continue
        item={**row,'reviewCategory':row['disposition'].upper(),'sourceDevices':[], 'sourceNodes':[], 'sourceSchemes':[],
              'workbookAliases':{col:cell(col,row['sourceRow']) for col in alias_columns},
              'workbookType':cell('S',row['sourceRow'])}
        for device_id in row['candidateDeviceIds']:
            d=devices[device_id]
            item['sourceDevices'].append({'id':device_id,'name':d['Name'],'serial':d['SerialNumber'],'type':types[d['EquipTypeId']]})
        for node_id in row['candidateNodeIds']:
            n=nodes.get(node_id);a=addresses.get(n.get('AddressId'),{}) if n else {}
            item['sourceNodes'].append({'id':node_id,'label':' '.join([text(a.get('Name')),text(n['Name'])]) if n else '[missing source node]'})
        for scheme_id in row['candidateSchemeIds']:
            scheme=schemes.get(scheme_id,{})
            item['sourceSchemes'].append({'id':scheme_id,'nodeId':scheme.get('NodeId'),
                                          'attachmentId':scheme.get('NodeEquipId'),'timeEnd':scheme.get('TimeEnd')})
        if any('calculator type differs' in r for r in row['reasons']) and len(item['sourceDevices'])==1:
            item['reviewCategory']=type_category(item['workbookType'],item['sourceDevices'][0]['type'])
        elif any('address not corroborated' in r for r in row['reasons']):
            aliases=[punctuation_key(v) for v in item['workbookAliases'].values() if text(v)]
            item['reviewCategory']='ADDRESS_PUNCTUATION_ONLY' if any(punctuation_key(n['label']) in aliases for n in item['sourceNodes']) else 'ADDRESS_ALIAS_REVIEW'
        output.append(item)
    return output


def render(items):
    counts=Counter(i['reviewCategory'] for i in items)
    esc=lambda v:escape(str(v if v is not None else ''),quote=True)
    rows=[]
    for i in items:
        aliases='<br>'.join(f'{esc(k)}: {esc(v)}' for k,v in i['workbookAliases'].items() if text(v))
        devices='<br>'.join(f'Equip {esc(d["id"])} · {esc(d["name"])} · {esc(d["serial"])} · {esc(d["type"])}' for d in i['sourceDevices']) or '—'
        nodes='<br>'.join(f'Node {esc(n["id"])} · {esc(n["label"])}' for n in i['sourceNodes']) or '—'
        binding='<br>'.join(f'Схема {esc(s["id"])} · Node {esc(s["nodeId"])} · NodeEquip {esc(s["attachmentId"])}' for s in i.get('sourceSchemes',[]))
        duplicate_rows=esc(i.get('duplicateSourceRows',[]))
        attachments=esc(i.get('candidateAttachmentIds',[]))
        rows.append(f'<tr data-category="{esc(i["reviewCategory"])}"><td>{i["sourceRow"]}</td><td>{esc(i["reviewCategory"])}</td><td>{aliases}<br>Вычислитель: {esc(i["rawCalculatorNumber"])}<br>Тип: {esc(i["workbookType"])}</td><td>{devices}</td><td>{nodes}<br>Привязки прибора: {attachments}<br>{binding}<br>Схемы: {esc(i["candidateSchemeIds"])}</td><td>{esc("; ".join(i["reasons"]))}<br>Повторяющиеся строки: {duplicate_rows}</td></tr>')
    options=''.join(f'<option value="{esc(k)}">{esc(k)} ({v})</option>' for k,v in sorted(counts.items()))
    return '''<!doctype html><html lang="ru"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Сверка УУТЭ: исключения</title><style>body{font:14px system-ui;margin:24px;color:#182a24}h1{font-size:25px}p{max-width:1000px;line-height:1.5}label{display:inline-block;margin:12px 20px 16px 0}input,select{font:inherit;padding:8px}table{border-collapse:collapse;width:100%}th,td{border:1px solid #ddd;padding:10px;text-align:left;vertical-align:top}th{background:#edf3ef;position:sticky;top:0}td{overflow-wrap:anywhere}tr[hidden]{display:none}.wrap{overflow:auto}small{color:#526159}</style>
<h1>Сверка УУТЭ: исключения</h1><p>Книга получена 22.09.2026; резервная копия Взлёт — 18.08.2026. Состояния могут различаться из-за даты снимка. Все строки требуют проверки; эта страница не изменяет книгу, базу или статус сопоставления.</p>
<p><small>TYPE_HYPHEN_ONLY — различается только дефис в типе. TYPE_SPECIFICITY_REVIEW — тип сокращён или различается по модели/контурам. ADDRESS_PUNCTUATION_ONLY — адрес совпадает после разделения знаков пунктуации на пробелы. ADDRESS_ALIAS_REVIEW — требуется проверка адреса. Ни одна категория не означает одобрение.</small></p>
<label>Категория <select id="category"><option value="">Все</option>'''+options+'''</select></label>
<label>Поиск по строкам <input id="search" type="search"></label><p id="count" role="status"></p>
<div class="wrap"><table><thead><tr><th>Строка</th><th>Категория</th><th>Книга</th><th>Прибор в копии Взлёт</th><th>Узел и схема</th><th>Причина</th></tr></thead><tbody>'''+''.join(rows)+'''</tbody></table></div>
<script>const category=document.getElementById('category'),search=document.getElementById('search'),rows=[...document.querySelectorAll('tbody tr')];function filter(){let count=0;for(const row of rows){row.hidden=!!((category.value&&row.dataset.category!==category.value)||!row.textContent.toLocaleLowerCase('ru').includes(search.value.toLocaleLowerCase('ru')));if(!row.hidden)count++}document.getElementById('count').textContent=`Показано: ${count} из ${rows.length}`}category.addEventListener('change',filter);search.addEventListener('input',filter);filter();</script></html>'''


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('report',type=Path);p.add_argument('identity',type=Path);p.add_argument('output',type=Path)
    a=p.parse_args();items=enrich(json.loads(a.report.read_text()),json.loads(a.identity.read_text()))
    a.output.mkdir(parents=True,exist_ok=True,mode=0o700)
    (a.output/'exceptions.json').write_text(json.dumps(items,ensure_ascii=False,indent=2)+'\n')
    (a.output/'review.html').write_text(render(items))
    print(dict(Counter(i['reviewCategory'] for i in items)))
