"""Compare a workbook's primary address to the node linked to an exact serial."""
import re
import unicodedata


STREET_DESIGNATORS = (
    ('street', r'\b(?:ул(?:ица)?)\b'),
    ('avenue', r'\b(?:проспект|просп|пр\s*-\s*кт|пркт)\b'),
    ('drive', r'\bпроезд\b'),
    ('lane', r'\b(?:переулок|пер)\b'),
    ('embankment', r'\b(?:набережная|наб)\b'),
    ('highway', r'\b(?:шоссе|ш)\b'),
    ('square', r'\b(?:площадь|пл)\b'),
    ('boulevard', r'\b(?:бульвар|бул|б\s*-\s*р)\b'),
)
CITY_PREFIX = re.compile(r'^(?:(?:город|г)\.?\s*)?(?:санкт[\s-]*петербург|спб)(?=[\s,./]|\Z)[\s,./]*')
HOUSE_MARKER = re.compile(r'(?<!\w)(?:дом|д)\.?\s*(?=[0-9])')
HOUSE_START = re.compile(r'(?<=[\s,])(?=[0-9])')
QUALIFIER = re.compile(r'^\s*[, ]*\s*(корпус|корп\.?|к\.?|строение|стр\.?|литера|лит\.?)\s*([0-9]+[а-яa-z]?|[а-яa-z])(?=\W|\Z)')
QUALIFIER_KIND = {'корпус':'corpus', 'корп':'corpus', 'к':'corpus', 'строение':'structure',
                   'стр':'structure', 'литера':'letter', 'лит':'letter'}

def address_text(value):
    words = unicodedata.normalize('NFKC', str(value)).casefold().split() if value is not None else []
    return ' '.join(words).replace('ё', 'е').translate(str.maketrans({'‐': '-', '‑': '-', '–': '-', '—': '-'}))

def street(value):
    value = CITY_PREFIX.sub('', address_text(value)).strip(' ,.')
    kinds = set()
    for kind, pattern in STREET_DESIGNATORS:
        value, count = re.subn(pattern, ' ', value)
        if count:
            kinds.add(kind)
    value = re.sub(r'\bпр\b', ' ', value)
    return ' '.join(re.findall(r'[a-zа-я0-9]+', value)), kinds

def same_street(left, right):
    left_name, left_kind = street(left)
    right_name, right_kind = street(right)
    return bool(left_name) and left_name == right_name and (not left_kind or not right_kind or left_kind == right_kind)

def building(value):
    value = address_text(value).lstrip(' ,.')
    value = re.sub(r'^(?:дом|д)\.?\s*(?=[0-9])', '', value)
    number = re.match(r'([0-9]{1,6})(?![0-9])', value)
    if not number:
        return None
    rest = value[number.end():]
    details = []
    compound = re.match(r'^\s*([/-])\s*([0-9]+[а-яa-z]?)(?=\W|\Z)', rest)
    if compound:
        details.append(('compound', compound.group(1) + compound.group(2)))
        rest = rest[compound.end():]
    else:
        qualifier = QUALIFIER.match(rest)
        if not qualifier:
            letter = re.match(r'^([а-яa-z])(?=\W|\Z)', rest)
            if letter:
                details.append(('number_suffix', letter.group(1)))
                rest = rest[letter.end():]
    while qualifier := QUALIFIER.match(rest):
        details.append((QUALIFIER_KIND[qualifier.group(1).rstrip('.')], qualifier.group(2)))
        rest = rest[qualifier.end():]
    if re.match(r'^\s*[,./-]?\s*(?:[0-9]|(?:корпус|корп|строение|стр|литера|лит)\b|с\.?\s*[0-9])', rest):
        return None
    return number.group(1), tuple(details)

def sheet_building(alias, source_street):
    alias = CITY_PREFIX.sub('', address_text(alias))
    for marker in HOUSE_MARKER.finditer(alias):
        if same_street(alias[:marker.start()], source_street):
            return building(alias[marker.end():])
    for start in HOUSE_START.finditer(alias):
        if same_street(alias[:start.start()], source_street):
            return building(alias[start.start():])
    return None

def compare_building(alias, street_name, node_name):
    exact = address_text(f'{street_name or ""} {node_name or ""}')
    if street_name and node_name and CITY_PREFIX.sub('', address_text(alias)) == exact:
        return 'EXACT_NORMALIZED'
    workbook = sheet_building(alias, street_name)
    current = building(node_name)
    if workbook and current:
        if workbook == current:
            return 'STREET_AND_BUILDING'
        if workbook[0] != current[0]:
            return 'DIFFERENT_HOUSE_NUMBER'
    return None
