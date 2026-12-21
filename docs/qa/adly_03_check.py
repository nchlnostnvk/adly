"""Offline cross-check of Adly pilot content in a debug APK. Uses only Python 3.10+."""
import argparse
from collections import Counter
import csv
from hashlib import sha256
import io
import json
from pathlib import Path
import sys
import wave
from zipfile import ZipFile

COURSE_HASH = "07eb0118f2c6291bb8e8a6278c04a409c046330aa1015d87ddb009b54641d8f9"
ROUTE = ("A0.01", "A0.02", "A0.03", "A0.04", "A0.check", "A1.01")
COUNTS = dict(listen=7, match=5, phonetics=5, cloze=5, chat=2, recall=5,
              reply_tiles=6, write=6, edit=2, read=2, build=1)
DICTATIONS = {
    "A0.02.08": ("M, E, I, E, R.", "B"),
    "A0.03.08": ("Sechs, eins, neun, vier.", "A"),
}


def require(ok, msg):
    if not ok:
        raise ValueError(msg)


def index(items, key="id"):
    data = {x[key]: x for x in items}
    require(len(items) == len(data), f"Duplicate {key}")
    return data


def inspect(apk, plan):
    raw = apk.read("assets/course/Adly_course_ru_de.json")
    require(sha256(raw).hexdigest() == COURSE_HASH, "Base course differs from 0.2.1")
    d = json.loads(raw)
    addon = json.loads(apk.read("assets/course/Adly_02R.json"))
    require(d["version"] == addon["base_version"] == "0.1.0", "Course version mismatch")
    mods = index(d["modules"])
    checks = index(d["checkpoints"], "stage")
    all_tasks = index([t for m in d["modules"] + d["checkpoints"] for t in m["tasks"]])
    repl, writing = index(addon["replacements"]), index(addon["writing"])
    require(len(all_tasks) == 392, "Unexpected number of base tasks")
    for kind, group in [("speak", repl), ("write", writing)]:
        require(set(group) == {i for i,t in all_tasks.items() if t["type"] == kind}, kind)
    require(len(repl) == len(writing) == 50, "Missing replacements or checks")
    require(sum(len(x["checks"]) for x in writing.values()) == 135, "Writing checks")
    lessons, audio = [], []

    def add(source, lines):
        for j, line in enumerate(lines):
            text, role = (line["text_de"], line["speaker"]) if isinstance(line, dict) else (line, "model")
            audio.append((source, j, role, text, f"assets/audio/{source}_{j}.wav"))

    for name in ROUTE:
        is_check = name == "A0.check"
        m = checks["A0"] if is_check else mods[name]
        require(len(m["tasks"]) == (6 if is_check else 8), name)
        if is_check:
            add(name, m["listening_de"])
            require(bool(m["reading_de"]), "Reading missing")
        else:
            require(len(m["lexicon"]) == 4, name)
        for src in m["tasks"]:
            task_id = src["id"]
            t = repl.get(task_id, src)
            lessons.append(t)
            if "script_de" in t:
                add(task_id, t["script_de"])
            if task_id in DICTATIONS:
                sentence, voice = DICTATIONS[task_id]
                require(sentence in src["prompt_ru"], task_id)
                add(task_id, [{"speaker": voice, "text_de": sentence}])
            if "choices" in t:
                require(0 <= t["correct_index"] < len(t["choices"]), task_id)
            if t["type"] == "edit":
                a,b = t["error_range_utf16"]
                draft = t["draft"].encode("utf-16le")
                require(draft[2*a:2*b].decode("utf-16le") == t["error_text"], task_id)
                updated = draft[:2*a] + t["choices"][t["correct_index"]].encode("utf-16le") + draft[2*b:]
                require(updated.decode("utf-16le") == t["corrected"], task_id)
            if t["type"] in ("reply_tiles", "build"):
                require(bool(t["accepted_orders"]), task_id)
                for answer in t["accepted_orders"]:
                    require(len(answer) == t.get("pick",len(t["tiles"])) and
                            not (Counter(answer) - Counter(t["tiles"])), task_id)
            if t["type"] == "match":
                require(sorted(t["correct_right_indices"]) == list(range(len(t["right_ru"]))), task_id)
            if t["type"] == "recall":
                require(sorted(t["lexicon_indices"]) == list(range(len(m["lexicon"]))), task_id)
    require(Counter(t["type"] for t in lessons) == COUNTS, "Pilot type counts")
    require(Counter(t["grading"] for t in lessons) == dict(key=30, self=10, rubric=6), "Grading")
    require(sum(len(writing[t["id"]]["checks"]) for t in lessons if t["type"] == "write") == 13,
            "Expected 13 pilot writing checks")
    require(len(audio) == len(set(a[-1] for a in audio)) == 36, "Audio count")
    companion = Path(__file__).with_name("ADLY_03_CONTENT.json")
    details = json.loads(companion.read_text(encoding="utf-8-sig"))
    require(tuple(details["route"]) == ROUTE and details["addon_revision"] == addon["revision"], "Pack revision")
    for tid, (line, _) in DICTATIONS.items():
        spec = details["dictations"][tid]
        require(spec["transcript_de"] == line and line not in spec["prompt_ru"], tid)
    for variant in details["checkpoint"]["variants"]:
        vid = variant["variant_id"]
        items = variant["tasks"]
        name, code = [items[i]["choices"][items[i]["correct_index"]] for i in ("A0.check.1", "A0.check.2")]
        expect = {"nora": ("Nora","0476"), "paul": ("Paul","7315")}
        require((name,code) == expect[vid], vid)
        numbers = "null eins zwei drei vier fünf sechs sieben acht neun".split()
        spoken = ", ".join(numbers[int(c)] for c in code)
        scene = variant["listening_de"]
        require(name in scene[0]["text_de"] and all(spoken in scene[k]["text_de"].lower() for k in (0,2)), vid)
        require(name in items["A0.check.6"]["example_de"] and name in items["A0.check.6"]["checks"][2]["tip_ru"], vid)
        add("A0.check." + vid, scene)
    require(len(audio) == len(set(a[-1] for a in audio)) == 42, "Repeated check variants")
    if plan:
        with plan.open("w", newline="", encoding="utf-8-sig") as file:
            csv.writer(file).writerows([("source","index","role","text_de","apk_path"), *audio])
    print("Source data OK: 46 tasks, 11 types, 13 writing checks. Does not verify runtime access.")
    return audio


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--plan", type=Path, help="Export suggested CSV for 42 WAV clips including variants")
    parser.add_argument("--audio", action="store_true", help="Require non-zero PCM WAV at suggested paths")
    args = parser.parse_args()
    if args.plan:
        require(args.plan.suffix.lower() == ".csv" and args.plan.resolve() != args.apk.resolve(),
                "Use a separate .csv path")
    with ZipFile(args.apk) as apk:
        plan = inspect(apk, args.plan)
        if args.audio:
            missing = []
            for *_, path in plan:
                if path not in apk.namelist():
                    missing.append(path)
                    continue
                with wave.open(io.BytesIO(apk.read(path)), "rb") as sound:
                    n = sound.getnframes()
                    require(sound.getsampwidth() == 2 and n > 0, path)
                    frames = sound.readframes(n)
                    require(len(frames) == n * 2 * sound.getnchannels() and any(frames), path)
            require(not missing, f"Missing {len(missing)} WAV files: " + ", ".join(missing))
            print("42 non-empty PCM WAV files present. Check voice assignment, meaning and sound separately.")


if __name__ == "__main__":
    try:
        main()
    except Exception as exc:
        print(f"FAIL: {exc}", file=sys.stderr)
        sys.exit(1)
