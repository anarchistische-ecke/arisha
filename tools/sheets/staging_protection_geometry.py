"""Span and column geometry for staging protection checks."""

from typing import Iterable, List, Sequence, Tuple

Span = Tuple[int, int]
Rectangle = Tuple[int, int, int, int]  # (row_start, row_end, column_start, column_end)


def subtract(span: Span, covered: Iterable[Span]) -> List[Span]:
    """Return sorted nonempty gaps in span after merging clipped coverage."""
    start, end = span
    clipped = sorted(
        (max(start, s), min(end, e))
        for s, e in covered
        if max(start, s) < min(end, e)
    )
    gaps: List[Span] = []
    cursor = start
    for s, e in clipped:
        if e <= cursor:
            continue
        if s > cursor:
            gaps.append((cursor, s))
        cursor = e
    if cursor < end:
        gaps.append((cursor, end))
    return gaps


def column_gaps(
    column: int,
    required: Span,
    protections: Iterable[Tuple[Rectangle, Sequence[Rectangle]]],
) -> List[Span]:
    """Return required rows not covered by any permission-checked protection."""
    coverage: List[Span] = []
    for parent, holes in protections:
        row_start, row_end, col_start, col_end = parent
        if not (col_start <= column < col_end):
            continue
        hole_rows = [
            (hole[0], hole[1])
            for hole in holes
            if hole[2] <= column < hole[3]
        ]
        coverage.extend(subtract((row_start, row_end), hole_rows))
    return subtract(required, coverage)
