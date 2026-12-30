CASES_LOAD = 4


def parse_shard(text: str) -> tuple:
    index, slash, count = text.partition("/")
    if not (slash and index.isdecimal() and count.isdecimal() and 1 <= int(index) <= int(count)):
        raise ValueError(f"--shard must be K/N with 1 <= K <= N, got {text!r}")
    return int(index), int(count)


def runs_cases(shard: tuple | None) -> bool:
    return shard is None or shard[0] == 1


def runs_of(shard: tuple | None, runs: list, with_cases: bool) -> list:
    if shard is None:
        return runs
    index, count = shard
    loads = [0] * count
    loads[0] = CASES_LOAD if with_cases else 0
    mine = []
    for run in runs:
        lightest = loads.index(min(loads))
        loads[lightest] += 1
        if lightest == index - 1:
            mine.append(run)
    return mine
