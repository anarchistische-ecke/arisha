"""Resolve the persistent production/recovery Compose files in one order."""
from pathlib import Path

PROJECT = 'vzljot-operations'
RELEASE_OVERLAY = 'deploy/compose.release.json'


def compose(root):
    root = Path(root).resolve()
    result = ['docker', 'compose', '--project-name', PROJECT, '--env-file', str(root / '.env.production'),
              '-f', str(root / 'compose.prod.yml')]
    for name in ('deploy/compose.homeserver.yml', RELEASE_OVERLAY):
        path = root / name
        if any(part.is_symlink() for part in (path, *path.parents)):
            raise ValueError('Linked runtime Compose configuration')
        if path.exists():
            if not path.is_file(): raise ValueError('Runtime Compose override is not a file')
            result += ['-f', str(path)]
    return result
