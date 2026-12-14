"""Deterministic ingredient-set inference, generation, and ranking."""

from __future__ import annotations

from collections import Counter, defaultdict
from collections.abc import Iterable, Mapping, Sequence
from dataclasses import dataclass
from itertools import combinations
from math import comb, fsum
from typing import TYPE_CHECKING, Literal
from uuid import UUID

if TYPE_CHECKING:
    from app.core.settings import Settings

SizeInferenceSource = Literal["RELEVANT_BOMS", "GLOBAL_BOMS", "DEFAULT_SIZES", "NONE"]


@dataclass(frozen=True)
class BomSizeAnalysis:
    sizes: tuple[int, ...]
    source: SizeInferenceSource


@dataclass(frozen=True)
class RankedCombination:
    ingredient_ids: tuple[UUID, ...]
    behavioral_score: float
    pair_score: float
    prior_score: float
    final_score: float


def analyze_bom_sizes(
    bom_members: Iterable[Iterable[UUID]], initial_scores: Mapping[UUID, float],
    *, available_count: int, selected_count: int, settings: Settings,
    requested_size: int | None = None,
) -> BomSizeAnalysis:
    lower = max(settings.ingredient_combo_min_size, selected_count + 1)
    upper = min(settings.ingredient_combo_max_size, settings.ingredient_combo_bundle_limit, available_count)
    if requested_size is not None:
        # Explicit size constrains generation; NONE means BOM size inference was not used.
        return BomSizeAnalysis((requested_size,) if lower <= requested_size <= upper else (), "NONE")
    if lower > upper:
        return BomSizeAnalysis((), "NONE")

    seeds = dict(sorted(
        ((ingredient, score) for ingredient, score in initial_scores.items() if score > 0),
        key=lambda item: (-item[1], item[0]),
    )[:settings.ingredient_combo_seed_count])
    unique_boms = {frozenset(members) for members in bom_members}
    global_counts: Counter[int] = Counter()
    relevant: dict[int, list[float]] = defaultdict(list)
    for members in unique_boms:
        size = len(members)
        if lower <= size <= upper:
            global_counts[size] += 1
            relevance = max((seeds.get(member, 0.0) for member in members), default=0.0)
            if relevance > 0:
                relevant[size].append(relevance)

    source: SizeInferenceSource
    if sum(map(len, relevant.values())) >= settings.ingredient_combo_min_relevant_boms:
        source = "RELEVANT_BOMS"
        weights = {size: fsum(values) for size, values in relevant.items()}
        counts = {size: len(values) for size, values in relevant.items()}
    elif global_counts:
        source = "GLOBAL_BOMS"
        weights = counts = dict(global_counts)
    else:
        sizes = tuple(size for size in (2, 3) if lower <= size <= upper)
        if not sizes:
            sizes = (lower,)
        sizes = sizes[:settings.ingredient_combo_max_recommended_sizes]
        return BomSizeAnalysis(sizes, "DEFAULT_SIZES" if sizes else "NONE")

    threshold = settings.ingredient_combo_size_plausibility * max(weights.values())
    ranked = sorted(weights, key=lambda size: (-weights[size], -counts[size], size))
    sizes = tuple(size for size in ranked if weights[size] >= threshold)
    return BomSizeAnalysis(sizes[:settings.ingredient_combo_max_recommended_sizes], source)


def combination_candidate_pool(
    initial_scores: Mapping[UUID, float], selected: set[UUID],
    neighbors: Mapping[UUID, Mapping[UUID, float]], *, pool_limit: int, pair_weight: float,
) -> dict[UUID, float]:
    eligible = initial_scores.keys()
    candidates = []
    for member in eligible - selected:
        links = neighbors.get(member, {})
        if initial_scores[member] > 0 or any(links.get(other, 0.0) > 0 for other in eligible - {member}):
            candidates.append(member)

    # Pair evidence competes with initial relevance so weak links cannot displace strong history.
    def priority(member):
        pair = max((neighbors.get(member, {}).get(chosen, 0.0) for chosen in selected), default=0.0)
        score = (1 - pair_weight) * initial_scores[member] + pair_weight * pair
        return -score, -pair, -initial_scores[member], member

    pool = sorted(candidates, key=priority)[:pool_limit]
    return {member: initial_scores[member] for member in (*sorted(selected), *pool)}


def generate_combinations(
    initial_scores: Mapping[UUID, float], selected: set[UUID],
    neighbors: Mapping[UUID, Mapping[UUID, float]], sizes: Sequence[int], *, pool_limit: int,
    pair_weight: float = 0.25,
) -> Iterable[tuple[UUID, ...]]:
    if not sizes or not selected.issubset(initial_scores):
        return
    scores = combination_candidate_pool(
        initial_scores, selected, neighbors, pool_limit=pool_limit, pair_weight=pair_weight,
    )
    pool = tuple(member for member in scores if member not in selected)
    fixed = tuple(sorted(selected))
    for size in dict.fromkeys(sizes):
        if size >= 2 and size > len(fixed):
            for missing in combinations(pool, size - len(fixed)):
                yield tuple(sorted(fixed + missing))


def rank_combinations(
    candidates: Iterable[tuple[UUID, ...]], behavior: Mapping[UUID, float], prior: Mapping[UUID, float],
    neighbors: Mapping[UUID, Mapping[UUID, float]], sizes: Sequence[int],
    *, weights: tuple[float, float, float], limit: int, selected: frozenset[UUID] = frozenset(),
) -> list[RankedCombination]:
    bw, pw, cw = weights
    ranked = []
    for members in candidates:
        if any(
            member not in selected and behavior.get(member, 0.0) <= 0 and prior.get(member, 0.0) <= 0
            and not any(neighbors.get(member, {}).get(other, 0.0) > 0 for other in members if other != member)
            for member in members
        ):
            continue
        size = len(members)
        b = fsum(behavior.get(member, 0.0) for member in members) / size
        c = fsum(prior.get(member, 0.0) for member in members) / size
        pairs = combinations(members, 2)
        p = fsum(neighbors.get(first, {}).get(second, 0.0) for first, second in pairs) / comb(size, 2)
        score = min(1.0, bw * b + pw * p + cw * c)
        if score > 0:
            ranked.append(RankedCombination(members, b, p, c, score))

    size_preference = {size: index for index, size in enumerate(sizes)}
    ranked.sort(key=lambda item: (-item.final_score, -item.behavioral_score, -item.pair_score,
                                  -item.prior_score, size_preference[len(item.ingredient_ids)],
                                  item.ingredient_ids))

    # Reserve the best result for each represented size, then fill by score.
    best_by_size = {}
    for index, item in enumerate(ranked):
        best_by_size.setdefault(len(item.ingredient_ids), index)
    limit = min(limit, 5)
    chosen = set(list(best_by_size.values())[:limit])
    for index in range(len(ranked)):
        if len(chosen) >= limit:
            break
        chosen.add(index)
    return [ranked[index] for index in sorted(chosen)]
