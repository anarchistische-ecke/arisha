#!/usr/bin/env python3
"""Pull verified frontend deployments from the public GitHub repository."""

from hashlib import sha256
import argparse
import fcntl
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tarfile
import tempfile
from urllib.error import HTTPError
from urllib.request import Request, urlopen

import host

TAG = 'frontend-deploy-queue'
WORKFLOW = '.github/workflows/verify.yml'
INPUTS = {'source-manifest.json', 'source.tar.gz', 'source.bundle', 'verification.tar.gz', 'expected-static.json'}
MAX_ASSET = 512 * 1024 * 1024
ACCOUNT = Path.home() / '.config/arisha/frontend-release-account.json'
COMMIT = re.compile(r'[a-f0-9]{40}')
ATTEMPT = re.compile(r'[a-f0-9]{40}-[a-f0-9]{12}')


def github(path):
    request = Request('https://api.github.com' + path, headers={'Accept': 'application/vnd.github+json'})
    with urlopen(request, timeout=30) as response:
        return json.load(response)


def candidates(repository, deployed):
    api = f'/repos/{repository}'
    try:
        release = github(f'{api}/releases/tags/{TAG}')
    except HTTPError as error:
        if error.code == 404:
            return []
        raise
    if release.get('draft') or release.get('tag_name') != TAG:
        return []
    assets = {asset['name']: asset for asset in release['assets'] if asset['state'] == 'uploaded'}
    workflow = github(f'{api}/actions/workflows/verify.yml/runs?branch=main&event=push&status=success&per_page=30')
    options = []
    for run in workflow['workflow_runs']:
        if not eligible_run(run, repository, deployed):
            continue
        asset = assets.get(asset_name(run))
        if asset and published(api, run):
            options.append((run['head_sha'], asset))
    return options


def published(api, run):
    jobs = github(f"{api}/actions/runs/{run['id']}/attempts/{run['run_attempt']}/jobs?per_page=100")['jobs']
    return any(job['name'] == 'Queue frontend production release' and job['head_sha'] == run['head_sha']
               and job['conclusion'] == 'success' and any(
                   step['name'] == 'Publish verified source' and step['conclusion'] == 'success'
                   for step in job['steps'])
               for job in jobs)


def eligible_run(run, repository, deployed):
    return (run.get('event') == 'push' and run.get('head_branch') == 'main'
            and (run.get('head_repository') or {}).get('full_name') == repository
            and run.get('path') == WORKFLOW and run.get('status') == 'completed'
            and run.get('conclusion') == 'success' and run.get('head_sha') != deployed
            and COMMIT.fullmatch(run.get('head_sha', '')) is not None
            and type(run.get('id')) is int and run['id'] > 0
            and type(run.get('run_attempt')) is int and run['run_attempt'] > 0)


def asset_name(run):
    return f"frontend-{run['head_sha']}-{run['id']}-{run['run_attempt']}.tar"


def git_mirror(repository, mirror):
    if not mirror.exists():
        subprocess.run(['git', 'init', '--bare', '--quiet', mirror], check=True)
    subprocess.run(['git', '--git-dir', mirror, 'fetch', '--quiet', '--no-tags',
                    f'https://github.com/{repository}.git', '+refs/heads/main:refs/heads/main'],
                   check=True, timeout=180)


def descendant(mirror, before, after):
    result = subprocess.run(['git', '--git-dir', mirror, 'merge-base', '--is-ancestor', before, after],
                            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    return result.returncode == 0


def require_release_scope(mirror, deployed, candidate):
    changed = subprocess.check_output(['git', '--git-dir', mirror, 'diff', '--name-only', '--no-renames',
                                       '-z', deployed, candidate, '--'])
    paths = [os.fsdecode(path) for path in changed.split(b'\0') if path]
    host.require(not host.non_frontend_paths(paths),
                 'Production has outstanding changes outside the frontend. Use the reviewed release procedure.')


def extract(source, archive):
    with tarfile.open(fileobj=archive, mode='r:') as bundle:
        members = bundle.getmembers()
        host.require(len(members) == len(INPUTS) and {member.name for member in members} == INPUTS
                     and all(member.isreg() and 0 < member.size <= MAX_ASSET for member in members),
                     'Release bundle has unexpected members')
        for member in members:
            with bundle.extractfile(member) as original, (source / member.name).open('xb') as target:
                shutil.copyfileobj(original, target)


def transfer(repository, asset, source):
    digest = asset.get('digest', '')
    size = asset.get('size')
    host.require(re.fullmatch(r'sha256:[a-f0-9]{64}', digest or '') and
                 type(size) is int and 0 < size <= MAX_ASSET, 'GitHub asset digest or size is invalid')
    url = f'https://github.com/{repository}/releases/download/{TAG}/{asset["name"]}'
    with tempfile.TemporaryFile(dir=source.parent) as archive, urlopen(url, timeout=120) as response:
        computed = sha256()
        remaining = size
        while remaining:
            block = response.read(min(remaining, 1024 * 1024))
            if not block:
                break
            remaining -= len(block)
            computed.update(block)
            archive.write(block)
        host.require(remaining == 0 and not response.read(1) and digest == 'sha256:' + computed.hexdigest(),
                     'Downloaded GitHub asset differs from its advertised size or SHA-256')
        archive.seek(0)
        extract(source, archive)


def execute(phase, attempt, credential=None):
    command = [sys.executable, host.ROOT / 'tools/release/host.py', phase, attempt]
    if credential is None:
        subprocess.run(command, check=True, stdin=subprocess.DEVNULL)
    else:
        with credential.open('rb') as stream:
            subprocess.run(command, check=True, stdin=stream)


def require_account():
    host.require(ACCOUNT.is_file() and not ACCOUNT.is_symlink() and ACCOUNT.stat().st_mode & 0o077 == 0,
                 'A private production release credential must be configured')


def reconcile_running_release(dry_run):
    current = host.read(host.CURRENT)
    running = host.image()
    if running == host.release_id(host.retained(current['candidate'])):
        return True
    # A reboot or expired session can interrupt inventory resume after a verified image switch.
    for attempt in host.QUEUE.iterdir():
        journal_path = attempt / 'application/execution.json'
        if not ATTEMPT.fullmatch(attempt.name) or not journal_path.is_file() or (attempt / 'receipt.json').exists():
            continue
        journal = host.read(journal_path)
        if journal.get('status') == 'DEPLOYED_VERIFIED' and journal.get('finalImageId') == running:
            marker = attempt / 'automatic-resume-attempted'
            host.require(not marker.exists(), f'Check {attempt} before resuming the running release')
            print(f'Completing inventory resume for verified release {attempt.name}', flush=True)
            if dry_run:
                return False
            require_account()
            marker.touch(exist_ok=False)
            execute('resume', attempt.name, ACCOUNT)
            return True
    raise RuntimeError('Running image differs from the release record; check the guarded application journal')


def release_once(repository, dry_run):
    if not reconcile_running_release(dry_run):
        return
    current = host.baseline()
    deployed = host.read(Path(current['candidate']) / 'release.json')['source_commit']
    options = candidates(repository, deployed)
    if not options:
        return
    mirror = host.QUEUE / 'main.git'
    git_mirror(repository, mirror)
    for commit, asset in options:
        if not (descendant(mirror, deployed, commit) and descendant(mirror, commit, 'refs/heads/main')):
            continue
        attempt = commit + '-' + sha256(asset['name'].encode()).hexdigest()[:12]
        directory = host.QUEUE / attempt
        if directory.exists():
            # Never restart a failed or interrupted attempt from the beginning.
            # A successful apply can be reconciled by the explicit host resume operation.
            return
        require_release_scope(mirror, deployed, commit)
        print(f'Found verified frontend release {commit} for attempt {attempt}', flush=True)
        if dry_run:
            return
        require_account()
        with tempfile.TemporaryDirectory(prefix='.poll-', dir=host.QUEUE) as temporary:
            source = Path(temporary)
            transfer(repository, asset, source)
            execute('reserve', attempt)
            for name in INPUTS:
                (source / name).rename(directory / 'source' / name)
        execute('stage', attempt)
        execute('deploy', attempt, ACCOUNT)
        return


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('repository', help='Canonical GitHub owner/repo')
    parser.add_argument('--dry-run', action='store_true', help='check the queue without downloading or deploying')
    args = parser.parse_args()
    host.require(re.fullmatch(r'[a-zA-Z0-9][a-zA-Z0-9-]*/[a-zA-Z0-9_.-]+', args.repository),
                 'Invalid GitHub repository')
    os.chdir(host.ROOT)
    os.umask(0o077)
    with (host.QUEUE / '.poll.lock').open('a') as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            return
        release_once(args.repository, args.dry_run)


if __name__ == '__main__':
    try:
        main()
    except (RuntimeError, ValueError, OSError, subprocess.SubprocessError, KeyError, tarfile.TarError) as error:
        sys.exit(str(error))
