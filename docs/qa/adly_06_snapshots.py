"""Verify read-only SQLite backups from the ADLY-06 emulator runs, without printing answers.

Pass a directory with consolidated database snapshots created using SQLite backup.
Never copy the main database of a running app without its WAL.
"""
import argparse
import contextlib
import json
import sqlite3
from pathlib import Path

TABLES = ("mission_runs", "attempts", "session", "daily_state", "practice_events", "bonus_state")
UPGRADES = ("complete", "order", "letter", "lina", "repeat", "card", "hint", "branches", "summary")


def check(ok, label):
    if not ok:
        raise ValueError(label)


def read(path):
    uri = path.resolve().as_uri() + "?mode=ro&immutable=1"
    with contextlib.closing(sqlite3.connect(uri, uri=True)) as db:
        db.row_factory = sqlite3.Row
        check(db.execute("pragma integrity_check").fetchone()[0] == "ok", path.name)
        check(db.execute("pragma user_version").fetchone()[0] == 6, path.name)
        return {t: list(db.execute(f"SELECT * FROM {t} ORDER BY rowid")) for t in TABLES}


def upgraded(directory):
    for point in UPGRADES:
        before = read(directory / f"{point}05.db")
        for stage in ("06", "restart"):
            after = read(directory / f"{point}{stage}.db")
            for table in TABLES:
                check(before[table] == after[table], f"{point}/{stage}/{table}")
        print(point, "equal at installation and restart", *(len(before[t]) for t in TABLES))


def route(directory):
    pack = json.loads(Path(__file__).with_name("ADLY_06_CONTENT.json").read_text(encoding="utf-8-sig"))
    order = pack["route"]
    for point, count, sections in [
        ("progress46", 46, 6), ("progress102", 102, 13), ("progress134", 134, 17),
        ("progress140", 140, 18), ("progress141", 141, 18), ("progress252", 252, 32),
        ("progress258", 258, 33), ("alt258", 258, 33), ("progress259", 259, 33),
        ("progress386", 386, 49), ("progress392", 392, 50), ("alt392", 392, 50),
    ]:
        rows = read(directory / f"{point}.db")
        runs = rows["mission_runs"]
        attempts = rows["attempts"]
        completed = list(dict.fromkeys(r["missionId"] for r in runs if r["completedAt"] is not None))
        check(completed == order[:sections], point + " sections")
        first = {}
        for run in runs:
            first.setdefault(run["missionId"], run)
        solved = {key for run in first.values() for key, step in json.loads(run["steps"]).items()
                  if step.get("done")}
        check(len(solved) == count and solved == {a["taskId"] for a in attempts}, point + " tasks")
        check(len({a["id"] for a in attempts}) == len(attempts), point + " duplicated attempts")
        for run in runs:
            mid = run["missionId"]
            revision = "03.1" if mid in order[:6] else "05.1" if mid in order[:18] else "06.1"
            check(run["revision"] == revision, mid + " revision")
            group = [a for a in attempts if a["runId"] == run["runId"]]
            check(all(a["revision"] == revision for a in group), mid + " attempt revision")
            if mid in ("A2.check", "B1.check"):
                check(run["plays"] == 2, mid + " plays")
                case = next(c for c in pack["checkpoints"] if c["id"] == mid)
                variant = next(v for v in case["variants"] if v["variant_id"] == run["variantId"])
                for task in variant["tasks"]:
                    answer = next(a for a in reversed(group) if a["taskId"] == task["id"])
                    if "correct_index" in task:
                        check(answer["answerIndex"] == task["correct_index"], task["id"])
                    if task["type"] == "reply_tiles":
                        sequence = [task["tiles"][i] for i in json.loads(answer["answer"])]
                        check(sequence in task["accepted_orders"], task["id"])
                    if task["type"] == "write":
                        check(answer["correct"] is None and len(json.loads(answer["checks"])) == 4, task["id"])
                    if task["type"] == "listen":
                        check(bool(answer["hintUsed"]) == task["id"].endswith(".2"), task["id"])
        daily = json.loads(rows["daily_state"][0]["payload"])
        if count == 392:
            ids = {run["runId"] for run in first.values()}
            letters = [a for a in attempts if a["runId"] in ids and a["checks"]]
            check(len(letters) == 50 and sum(len(json.loads(a["checks"])) for a in letters) == 135, "letters")
            check(len(daily["cards"]) == 368, "cards")
        if point.startswith("alt"):
            check(runs[-1]["variantId"] == ("garten" if count == 258 else "werkstatt"), point)
        print(point, len(completed), len(solved), len(attempts), len(daily["cards"]))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    parser.add_argument("--only", choices=["route", "updates"])
    args = parser.parse_args()
    if args.only != "updates":
        route(args.directory)
    if args.only != "route":
        upgraded(args.directory)
