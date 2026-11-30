"""Publish one scheduled reconciliation result on a private local filesystem."""
from contextlib import suppress
import fcntl
import os

from read_staging_events import ExportError


def publish_scheduled_report(directory, build_report, encode_report):
    directory_fd = os.open(directory, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW)
    try:
        details = os.fstat(directory_fd)
        if details.st_uid != os.getuid() or details.st_mode & 0o077:
            raise ExportError('The scheduled reconciliation directory must be owner-only')
        try:
            fcntl.flock(directory_fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            raise ExportError('A scheduled reconciliation for this directory is already running') from None

        with suppress(FileNotFoundError):
            os.unlink('pending.json', dir_fd=directory_fd)
        report = build_report()
        encoded = encode_report(report) + b'\n'
        descriptor = os.open('pending.json', os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600, dir_fd=directory_fd)
        try:
            with os.fdopen(descriptor, 'wb') as stream:
                stream.write(encoded)
                stream.flush()
                os.fsync(stream.fileno())
            os.replace('pending.json', 'latest.json', src_dir_fd=directory_fd, dst_dir_fd=directory_fd)
        finally:
            with suppress(FileNotFoundError):
                os.unlink('pending.json', dir_fd=directory_fd)
        os.fsync(directory_fd)
        return report
    finally:
        os.close(directory_fd)
