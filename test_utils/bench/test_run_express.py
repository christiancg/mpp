import unittest

from run_express import medians, parse_result, problems, render, rotated


def row(engine, rate, workers=None, **changes):
    return {"engine": engine, "workers": workers, "test": "read", "clients": 16, "requests_per_s": rate, "cores": 4.0,
            "p50_ms": 0.2, "p99_ms": 1.0, "max_ms": 9.0, "bad_status": 0, "dropped": 0, "unanswered_saves": None,
            **changes}


class ParseResultTest(unittest.TestCase):
    def test_reads_the_result_line_among_the_wrk_output(self):
        parsed = parse_result("Running 10s test\n  2 threads\nRESULT requests=120 us=2000000 p50=0.250 bad_status=0\n")
        self.assertEqual({"requests": 120.0, "us": 2000000.0, "p50": 0.25, "bad_status": 0.0}, parsed)

    def test_output_without_a_result_is_an_error(self):
        with self.assertRaises(RuntimeError):
            parse_result("unable to connect to mpp:8990")


class RotatedTest(unittest.TestCase):
    def test_every_round_starts_with_the_next_engine(self):
        engines = ["a", "b", "c"]
        self.assertEqual([["a", "b", "c"], ["b", "c", "a"], ["c", "a", "b"], ["a", "b", "c"]],
                         [rotated(engines, turn) for turn in range(4)])


class MediansTest(unittest.TestCase):
    def test_takes_the_median_of_the_rounds_and_the_fastest_worker_count(self):
        rows = [row("postgres", rate, 4) for rate in (10, 90, 20)] + [row("postgres", rate, 8) for rate in (30, 31, 5)]
        best = medians(rows)["read", 16, "postgres"]
        self.assertEqual((30, 8), (best["requests_per_s"], best["workers"]))


class ProblemsTest(unittest.TestCase):
    def test_saves_in_flight_at_the_end_are_expected(self):
        self.assertEqual([], problems(row("mpp", 1, unanswered_saves=16)))

    def test_lost_or_duplicated_saves_and_error_statuses_are_reported(self):
        self.assertEqual(1, len(problems(row("mpp", 1, unanswered_saves=-1))))
        self.assertEqual(1, len(problems(row("mpp", 1, unanswered_saves=17))))
        self.assertEqual(1, len(problems(row("mpp", 1, bad_status=3))))


class RenderTest(unittest.TestCase):
    def test_marks_the_fastest_and_lists_problems(self):
        summary = render([row("mpp", 1000), row("postgres", 2000, 4, bad_status=2)])
        self.assertIn("| Read one document by id | 1,000 (4.0 cores, p99 1.00 ms) | **2,000** (4.0 cores", summary)
        self.assertIn("PROBLEM: postgres read with 16 clients: 2 error statuses", summary)
        self.assertNotIn("MySQL", summary)


if __name__ == "__main__":
    unittest.main()
