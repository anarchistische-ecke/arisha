"""Validate and read the bounded comparison ZIP layout emitted by Arisha."""
import re
import stat
from zipfile import ZIP_DEFLATED, ZIP_STORED

MAX_ITEMS = 200
MAX_MANIFEST = 1024 * 1024
MAX_ITEM = 16 * 1024 * 1024
MAX_CONTENT = 129 * 1024 * 1024
MAX_ZIP = 140 * 1024 * 1024
ITEM_PATH = re.compile(r'items/(0|-?[1-9][0-9]{0,9})\.txt')


def inventory(archive):
    entries = archive.infolist()
    if len(entries) > MAX_ITEMS + 1:
        raise ValueError('Too many archive entries')
    members, total = {}, 0
    for entry in entries:
        name = entry.filename
        item = ITEM_PATH.fullmatch(name)
        if (entry.orig_filename != name or name in members or
                (name != 'manifest.json' and
                 (item is None or not -(2**31) <= int(item.group(1)) < 2**31))):
            raise ValueError('Invalid or repeated archive member name')
        mode = stat.S_IFMT(entry.external_attr >> 16) if entry.create_system == 3 else 0
        if (entry.is_dir() or mode not in (0, stat.S_IFREG) or entry.flag_bits & 1 or
                entry.compress_type not in (ZIP_STORED, ZIP_DEFLATED)):
            raise ValueError('Invalid archive member type')
        limit = MAX_MANIFEST if name == 'manifest.json' else MAX_ITEM
        total += entry.file_size
        if not 0 <= entry.file_size <= limit or total > MAX_CONTENT:
            raise ValueError('Archive content exceeds its bound')
        members[name] = entry
    if 'manifest.json' not in members:
        raise ValueError('Missing candidate manifest')
    return members


def read_member(archive, info):
    with archive.open(info) as reader:
        content = reader.read(info.file_size + 1)
    if len(content) != info.file_size:
        raise ValueError('Archive member length differs from its metadata')
    return content
