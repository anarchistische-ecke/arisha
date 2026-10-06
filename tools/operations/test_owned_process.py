import os
from pathlib import Path
import signal
import subprocess
import sys
import tempfile
import time
import unittest

from owned_process import run_owned


class OwnedProcessTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.directory = Path(self.temp.name)
        self.ready = self.directory / 'ready'
        self.cleaned = self.directory / 'cleaned'
        script = self.directory / 'child.py'
        script.write_text('''import os, signal
from pathlib import Path
def terminate(signum, frame): raise SystemExit(143)
signal.signal(signal.SIGTERM, terminate)
try:
    Path(%r).write_text(str(os.getpid()))
    while True: signal.pause()
finally:
    Path(%r).write_text('SYNTHETIC CLEANUP FINISHED')
''' % (str(self.ready), str(self.cleaned)))
        self.command = [sys.executable, str(script)]

    def assert_cleaned(self):
        self.assertTrue(self.cleaned.exists())
        with self.assertRaises(ProcessLookupError): os.kill(int(self.ready.read_text()), 0)

    def test_timeout_waits_for_child_cleanup_and_reaps_the_process(self):
        with self.assertRaises(subprocess.TimeoutExpired): run_owned(self.command, timeout=1)
        self.assert_cleaned()

    def terminate_parent(self, signal_number):
        code = ('from owned_process import install_termination_handler, run_owned; '
                'install_termination_handler(); run_owned(%r, timeout=120)' % self.command)
        env = os.environ.copy()
        env['PYTHONPATH'] = str(Path(__file__).resolve().parent)
        parent = subprocess.Popen([sys.executable, '-c', code], env=env)
        try:
            deadline = time.monotonic() + 5
            while not self.ready.exists() and parent.poll() is None and time.monotonic() < deadline:
                time.sleep(.01)
            self.assertTrue(self.ready.exists())
            parent.send_signal(signal_number)
            self.assertEqual(128 + signal_number, parent.wait(timeout=5))
            self.assert_cleaned()
        finally:
            if parent.poll() is None:
                parent.send_signal(signal.SIGTERM)
                parent.wait(timeout=5)

    def test_parent_sigterm_finishes_owned_child_before_exiting(self):
        self.terminate_parent(signal.SIGTERM)

    def test_parent_ssh_hangup_finishes_owned_child_before_exiting(self):
        self.terminate_parent(signal.SIGHUP)

    def test_parent_interrupt_finishes_owned_child_before_exiting(self):
        self.terminate_parent(signal.SIGINT)

    def test_nonzero_exit_is_not_reported_as_success(self):
        with self.assertRaises(subprocess.CalledProcessError) as failed:
            run_owned([sys.executable, '-c', 'raise SystemExit(7)'], timeout=5)
        self.assertEqual(7, failed.exception.returncode)

    def test_caller_can_allow_bounded_service_recovery_after_termination(self):
        script = Path(self.command[1])
        script.write_text(script.read_text().replace("finally:\n", "finally:\n    import time; time.sleep(.2)\n"))
        with self.assertRaises(subprocess.TimeoutExpired): run_owned(self.command, timeout=.2, cleanup_timeout=2)
        self.assert_cleaned()

    def test_invalid_cleanup_bounds_are_refused_before_launching(self):
        for value in (0, -1, 601):
            with self.assertRaises(ValueError): run_owned(self.command, timeout=1, cleanup_timeout=value)
        self.assertFalse(self.ready.exists())


if __name__ == '__main__': unittest.main()
