"""Wait for owned recovery process groups and finish cleanup before erasing plaintext."""
import os
import signal
import subprocess


def install_termination_handler():
    def terminate(signum, frame):
        raise SystemExit(128 + signum)
    for name in ('SIGTERM', 'SIGINT', 'SIGHUP'):
        if hasattr(signal, name): signal.signal(getattr(signal, name), terminate)


def run_owned(command, timeout, cleanup_timeout=30, **kwargs):
    if not isinstance(cleanup_timeout, (int, float)) or not 0 < cleanup_timeout <= 600:
        raise ValueError('Owned cleanup timeout must be positive and at most ten minutes')
    process = subprocess.Popen(command, start_new_session=True, **kwargs)
    try:
        code = process.wait(timeout=timeout)
        if code:
            raise subprocess.CalledProcessError(code, command)
    finally:
        if process.poll() is None:
            try:
                os.killpg(process.pid, signal.SIGTERM)
            except ProcessLookupError:
                pass
            try:
                process.wait(timeout=cleanup_timeout)
            except subprocess.TimeoutExpired:
                try:
                    os.killpg(process.pid, signal.SIGKILL)
                except ProcessLookupError:
                    pass
                process.wait(timeout=5)
