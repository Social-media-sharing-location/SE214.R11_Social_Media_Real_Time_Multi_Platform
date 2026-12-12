"""Plain vector maths for embeddings."""

from collections.abc import Sequence

import numpy as np


def cosine(a: Sequence[float] | None, b: Sequence[float] | None) -> float:
    """Cosine similarity in [-1, 1]; 0 when the vectors differ in size or one is all zeros."""
    if a is None or b is None or len(a) != len(b):
        return 0.0
    x, y = np.asarray(a, dtype=float), np.asarray(b, dtype=float)
    norm = float(np.linalg.norm(x) * np.linalg.norm(y))
    return 0.0 if norm == 0 else float(np.dot(x, y) / norm)


class VectorIndex:
    """Many embeddings normalised once, so the cosine against any query is a single matrix-vector product.

    ``cosine`` converts both operands from Python lists on every call. Ranking compares each query (taste, dismissed
    place, MMR pick) with hundreds of place vectors, so the conversion dominated the run time. Here every vector is
    converted and scaled to unit length once: cos(q, v) = (q / |q|) . (v / |v|), and n cosines are ``units @ q``.

    Semantics match ``cosine``: a missing vector, a vector of another size and an all-zero vector score 0.0. Vectors
    are grouped by size so the rare mixed-size input keeps the pairwise rule "different sizes compare as 0".
    """

    def __init__(self, vectors: Sequence[Sequence[float] | np.ndarray | None]) -> None:
        self._count = len(vectors)
        rows_by_size: dict[int, list[int]] = {}
        for position, vector in enumerate(vectors):
            if vector is not None:
                rows_by_size.setdefault(len(vector), []).append(position)
        # size -> (positions of vectors with that size, their unit-length rows)
        self._blocks = {
            size: (np.array(rows), _unit(np.array([vectors[row] for row in rows], dtype=float)))
            for size, rows in rows_by_size.items()
        }

    def cosines(self, query: Sequence[float] | np.ndarray | None) -> np.ndarray:
        """Cosine of ``query`` with every indexed vector, in input order (0.0 where undefined)."""
        result = np.zeros(self._count)
        block = None if query is None else self._blocks.get(len(query))
        if block is not None:
            rows, units = block
            result[rows] = units @ _unit(np.asarray(query, dtype=float))
        return result


def _unit(values: np.ndarray) -> np.ndarray:
    """Scale a vector, or each row of a matrix, to length 1. All-zero input stays zero (its cosine is 0)."""
    norms = np.linalg.norm(values, axis=-1, keepdims=True)
    return np.divide(values, norms, out=np.zeros_like(values), where=norms > 0)
