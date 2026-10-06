"""Guard disposable upgrade resources and run the pinned application's migrations."""
import json
import re
import subprocess
from runtime_images import POSTGRES_IMAGE, immutable_image


def inspect(kind, name):
    command = ['docker', 'inspect', name] if kind == 'container' else ['docker', kind, 'inspect', name]
    return json.loads(subprocess.check_output(command, timeout=15, stderr=subprocess.DEVNULL))[0]


def require_isolated(name, network, read=inspect, app=False, volume=False, image_id=None,
                     postgres_image=POSTGRES_IMAGE):
    immutable_image(postgres_image)
    if not re.fullmatch(r'vzljot-restore-[a-f0-9]{12}', name) or network != name + '-net':
        raise ValueError('Only generated restore resources may be changed')
    data = read('network', network)
    allowed = {name, name + '-app', name + '-proxy', name + '-migrate'}
    if data.get('Name') != network or data.get('Internal') is not True or any(
            item.get('Name') not in allowed for item in data.get('Containers', {}).values()):
        raise ValueError('Restore network isolation differs')
    database = read('container', name)
    if (database.get('Name') != '/' + name or set(database['NetworkSettings']['Networks']) != {network}
            or database['Config']['Image'] != postgres_image
            or postgres_image.startswith('sha256:') and database.get('Image') != postgres_image):
        raise ValueError('Restore database identity differs')
    if app:
        application = read('container', name + '-app')
        if application.get('Name') != '/' + name + '-app' or application.get('Image') != image_id:
            raise ValueError('Restore application identity differs')
        if set(application['NetworkSettings']['Networks']) != {network}:
            raise ValueError('Restore application network differs')
        if volume and not any(item.get('Type') == 'volume' and item.get('Name') == name + '-artifacts'
                              and item.get('Destination') == '/app/artifacts' for item in application.get('Mounts', [])):
            raise ValueError('Restore artifact volume differs')


def migrate(name, network, image_id, sql, role_sql, read=inspect, run=subprocess.run,
            postgres_image=POSTGRES_IMAGE):
    require_isolated(name, network, read, postgres_image=postgres_image)
    if not re.fullmatch(r'sha256:[a-f0-9]{64}', image_id):
        raise ValueError('Migration requires a pinned image ID')
    def version():
        return int(sql("SELECT coalesce(max(version::integer),0) FROM flyway_schema_history WHERE success AND version~'^[0-9]+$'"))
    before = version()
    migration = name + '-migrate'
    created = False
    try:
        run(['docker', 'create', '--pull=never', '--name', migration, '--network', network,
             '-e', 'MIGRATION_ONLY=true', '-e', 'POSTGRES_URL=jdbc:postgresql://' + name + ':5432/vzljot_operations',
             '-e', 'POSTGRES_USER=vzljot_migrator', '-e', 'POSTGRES_PASSWORD=isolated-trust-only', image_id],
            check=True, timeout=30, stdout=subprocess.DEVNULL)
        created = True
        run(['docker', 'start', '-a', migration], check=True, timeout=180, stdout=subprocess.DEVNULL)
        # docker start -a can return zero even when the process exits nonzero: check the container itself.
        state = read('container', migration)['State']
        if state.get('Running') or state.get('ExitCode') != 0:
            raise RuntimeError('Isolated candidate migrations failed')
        sql(role_sql)
        after = version()
        if after < before or int(sql('SELECT count(*) FROM flyway_schema_history WHERE NOT success')):
            raise RuntimeError('Isolated migration history is invalid')
        return {'result': 'PASS', 'beforeVersion': before, 'afterVersion': after,
                'imageId': image_id, 'role': 'vzljot_migrator', 'productionModified': False}
    finally:
        if created:
            run(['docker', 'rm', '-f', migration], check=True, timeout=30, stdout=subprocess.DEVNULL)
