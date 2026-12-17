import csv
import statistics
import sys
from collections import defaultdict


def summarize(filename):
    print(filename)
    data = defaultdict(list)
    with open(filename, newline="") as f:
        for row in csv.DictReader(f):
            data[int(row["period"]), row["route"], int(row["round"])].append(row)
    assert len(data) == 48
    for period in [0, 10, 1]:
        for route in ["DIRECT", "PICTURE", "SPLIT", "WHOLE"]:
            stats = []
            for r in range(4):
                rows = data[period, route, r]
                assert [int(x["sample"]) for x in rows] == list(range(160))
                assert len({(x["builds"], x["batch_ns"]) for x in rows}) == 1
                builds = int(rows[0]["builds"])
                expected = 160 if route in ("DIRECT", "WHOLE") else {0: 0, 10: 16, 1: 160}[period]
                assert builds == expected
                wall = sorted(int(x["submit_ns"]) / 1e6 for x in rows)
                batch = int(rows[0]["batch_ns"]) / 160e6
                assert min(wall) > 0 and batch >= statistics.mean(wall)
                stats.append((batch, wall[79], wall[151]))
            medians = ["%.3f" % statistics.median(s) for s in zip(*stats)]
            print(period, route, builds, *medians, "batches", *[round(x[0], 3) for x in stats])


if __name__ == "__main__":
    for path in sys.argv[1:]:
        summarize(path)
