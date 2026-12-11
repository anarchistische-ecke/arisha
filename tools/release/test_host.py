import unittest

import host


class FrontendChangesTest(unittest.TestCase):
    def test_allows_frontend_and_launcher_edits(self):
        before = {'frontend/index.html': 'old', 'docs/guide.md': 'same'}
        after = {'frontend/app.js': 'new', 'docs/guide.md': 'same', 'tools/release/host.py': 'new'}
        self.assertEqual(host.frontend_changes(before, after), set())

    def test_rejects_changes_and_deletions_outside_allowed_paths(self):
        before = {'frontend-tools/script.js': 'old', 'backend/old.java': 'old', 'README.md': 'same'}
        after = {'frontend-tools/script.js': 'new', 'compose.prod.yml': 'new', 'README.md': 'same'}
        self.assertEqual(host.frontend_changes(before, after),
                         {'frontend-tools/script.js', 'backend/old.java', 'compose.prod.yml'})


if __name__ == '__main__':
    unittest.main()
