"""Immutable default images shared by recovery packaging and isolated restore."""
import re

POSTGRES_IMAGE = 'postgres:18.6-alpine3.23@sha256:885cf05d376c7cf27afef02073e6bdac3841252537f16e244fd1c1e6a7c99fb1'
PROXY_IMAGE = 'caddy:2-alpine@sha256:6aeddd44c3078b0f9a35206472a11420648a79c184603ef95957d0a20044cb2b'


def immutable_image(value):
    if not isinstance(value, str) or not re.fullmatch(r'(?:sha256:|[A-Za-z0-9./:_-]+@sha256:)[a-f0-9]{64}', value):
        raise ValueError('Recovery dependency must use an immutable image ID or digest')
    return value
