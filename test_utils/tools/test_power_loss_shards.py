import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from durability.regression_seeds import REGRESSION_SEEDS
from durability.shards import CASES_LOAD, parse_shard, runs_cases, runs_of


class PowerLossShardsTest(unittest.TestCase):

    def test_every_run_lands_in_exactly_one_shard(self):
        for count in range(1, 5):
            for with_cases in (True, False):
                shards = [runs_of((index, count), REGRESSION_SEEDS, with_cases) for index in range(1, count + 1)]
                self.assertEqual(sorted(REGRESSION_SEEDS), sorted(run for shard in shards for run in shard))

    def test_the_kill_cases_run_in_one_shard_and_count_towards_its_load(self):
        shards = [(1, 2), (2, 2)]
        self.assertEqual([True, False], [runs_cases(shard) for shard in shards])
        first, second = (len(runs_of(shard, REGRESSION_SEEDS, True)) for shard in shards)
        self.assertLessEqual(abs(first + CASES_LOAD - second), 1)

    def test_without_the_kill_cases_the_seeds_split_evenly(self):
        first, second = (len(runs_of(shard, REGRESSION_SEEDS, False)) for shard in ((1, 2), (2, 2)))
        self.assertLessEqual(abs(first - second), 1)

    def test_no_shard_runs_everything(self):
        self.assertTrue(runs_cases(None))
        self.assertEqual(REGRESSION_SEEDS, runs_of(None, REGRESSION_SEEDS, True))

    def test_a_malformed_shard_is_refused(self):
        self.assertEqual((2, 3), parse_shard("2/3"))
        for text in ("", "1", "0/2", "3/2", "a/2", "1/0", "1/2/3", "-1/2"):
            with self.assertRaises(ValueError):
                parse_shard(text)


if __name__ == "__main__":
    unittest.main()
