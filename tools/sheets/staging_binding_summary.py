"""Summary of staging BA:BD binding rows without exposing row data."""

from collections import Counter

from read_staging_projection import binding, literal_identity, raw_cell


class BindingSummary:
    """Aggregate row-level validation results for the BA:BD projection."""

    HEADINGS = (
        '_app_uute_id',
        '_app_version',
        '_app_sync_status',
        '_app_projected_at',
    )

    def __init__(self):
        self._headings = 'MISSING'
        self._bound_rows = 0
        self._invalid_rows = 0
        self._id_counts = Counter()

    def add(self, row_number, row):
        """Record one projected row; BA:BD map to columns 1-4."""
        cells = [raw_cell(row, i) for i in range(1, 5)]
        if not any(cells):
            return
        if row_number == 1:
            expected = [{'stringValue': title} for title in self.HEADINGS]
            self._headings = 'MATCH' if cells == expected else 'UNEXPECTED'
            return
        bound, _ = binding(literal_identity(cells[0]), cells[1])
        if bound is None:
            self._invalid_rows += 1
            return
        self._bound_rows += 1
        self._id_counts[bound] += 1

    def report(self):
        """Return aggregate headings and counts only."""
        return {
            'headings': self._headings,
            'boundRows': self._bound_rows,
            'invalidRows': self._invalid_rows,
            'duplicateIds': sum(1 for count in self._id_counts.values() if count > 1),
        }
