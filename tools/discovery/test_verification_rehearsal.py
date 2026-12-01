import copy
import unittest

from run_verification_rehearsal import IMAGE, SOURCE_NAME, source_details, validate


def discovery_container():
    return {'Name': '/' + SOURCE_NAME, 'Image': IMAGE, 'State': {'Status': 'exited', 'Running': False},
        'HostConfig': {'NetworkMode': 'none', 'PortBindings': {}},
        'Mounts': [{'Type': 'volume', 'Name': SOURCE_NAME, 'Destination': '/var/opt/mssql'}],
        'Config': {'Env': ['MSSQL_SA_PASSWORD=synthetic=fixture']}}


def observation(commit):
    return {'commitMode': commit, 'staleRows': 0, 'staleDateRows': 0, 'appliedRows': 1,
        'markerVerified': True, 'verifiedAfterTransaction': True, 'rowVersionChanged': False,
        'editTimeChanged': False, 'editUserChanged': False}


class VerificationRehearsalTest(unittest.TestCase):
    def test_accepts_the_retained_local_clone_source(self):
        self.assertEqual(source_details(discovery_container()), (SOURCE_NAME, 'synthetic=fixture'))

    def test_refuses_running_published_or_different_sources(self):
        mutations = (
            ('Name', '/unrelated'), ('Image', 'other-image'),
            ('State', {'Status': 'running', 'Running': True}),
            ('HostConfig', {'NetworkMode': 'bridge', 'PortBindings': {}}),
            ('HostConfig', {'NetworkMode': 'none', 'PortBindings': {'1433/tcp': ['1433']}}),
            ('Mounts', [{'Type': 'bind', 'Name': SOURCE_NAME, 'Destination': '/var/opt/mssql'}]),
            ('Config', {'Env': ['MSSQL_SA_PASSWORD=']}),
        )
        for field, changed in mutations:
            with self.subTest(field=field, changed=changed):
                value = discovery_container()
                value[field] = changed
                with self.assertRaises(ValueError):
                    source_details(value)

    def test_evidence_requires_both_transaction_modes_and_stale_guards(self):
        rollback, commit = observation(False), observation(True)
        validate(rollback, commit)
        for field, value in (('commitMode', True), ('staleRows', 1), ('staleDateRows', 1), ('appliedRows', 0),
                             ('markerVerified', False), ('verifiedAfterTransaction', False), ('rowVersionChanged', None)):
            with self.subTest(field=field):
                changed = copy.copy(rollback)
                changed[field] = value
                with self.assertRaises(ValueError):
                    validate(changed, commit)
