"""Check ADLY-04 content against the accepted or updated APK. Python 3.10+, standard library."""
from argparse import ArgumentParser
import csv
import io
import json
from pathlib import Path
import sys
import wave
from zipfile import ZipFile


def require(condition, message):
    if not condition:
        raise ValueError(message)


def index(items, key="id"):
    result = {x[key]: x for x in items}
    require(len(items) == len(result) and all(result), "Invalid or duplicate " + key)
    return result


def main():
    parser = ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--built", action="store_true", help="Also check the added data and word WAVs inside 0.4.0")
    parser.add_argument("--export", type=Path, help="Write word audio plan as CSV")
    args = parser.parse_args()
    content = json.loads(Path(__file__).with_name("ADLY_04_CONTENT.json").read_text(encoding="utf-8-sig"))
    with ZipFile(args.apk) as archive:
        def asset(name):
            return json.loads(archive.read("assets/course/" + name + ".json").decode("utf-8-sig"))
        d, a, b = [asset(name) for name in ("Adly_course_ru_de", "Adly_02R", "Adly_03")]
        require((content["base_version"], content["addon_revision"], content["pilot_revision"]) ==
                (d["version"], a["revision"], b["pilot_revision"]), "Unexpected source revision")
        require(d["review"]["intervals_days"] == [1,3,7,14,30], "Intervals")
        if args.built:
            require(asset("Adly_04") == content, "Adly_04.json differs from reference")
        sections = index(d["modules"])
        sections["A0.check"] = index(d["checkpoints"], "stage")["A0"]
        pilot = [sections[k] for k in b["route"]]
        repl = index(a["replacements"])
        active = index([repl.get(t["id"], t) for m in pilot for t in m["tasks"]])
        links = index(content["task_links"], "task_id")
        words, rules = index(content["words"]), index(content["rules"])
        require(len(active)==46 and set(links)==set(active), "Task coverage")
        require(len(words)==20 and len(rules)==15, "Word or topic count")
        expected = {(m["id"],i) for m in pilot if "lexicon" in m for i in range(len(m["lexicon"]))}
        require({(w["module_id"],w["lexicon_index"]) for w in words.values()}==expected, "Lexicon coverage")
        require(len({x["audio_path"] for x in words.values()})==len(words), "Audio collision")
        for wid, w in words.items():
            src = sections[w["module_id"]]["lexicon"][w["lexicon_index"]]
            require(all(w[k]==src[k] for k in ("de","ru")), wid)
            require(w["rule_id"] in rules and all(w[k].strip() for k in ("example_de","example_ru","spoken_de")), wid)
            require(w["audio_path"] == "audio/words/"+wid+".wav", wid)
            if args.built:
                with wave.open(io.BytesIO(archive.read("assets/"+w["audio_path"])), "rb") as wav:
                    frames=wav.getnframes()
                    require(wav.getsampwidth()==2 and wav.getnchannels()==1 and frames>0, wid)
                    data=wav.readframes(frames)
                    require(len(data)==frames*2 and any(data), wid)
        for rid, rule in rules.items():
            p=rule["practice"]
            require(rule["module_id"] in b["route"] and len(rule["examples"])==2, rid)
            require(p["id"]=="practice."+rid and p["id"] not in active, rid)
            require(0<=p["correct_index"]<len(p["choices"])==len(set(p["choices"])),rid)
        for tid, link in links.items():
            require(link["rule_ids"] and set(link["rule_ids"])<=rules.keys(),tid)
            require(set(link["word_ids"])<=words.keys(),tid)
            if active[tid]["type"] in ("match","recall"):
                require(set(link["word_ids"])=={k for k,w in words.items() if w["module_id"]==tid.rsplit(".",1)[0]},tid)
        for key, items in (("rule_ids",rules),("word_ids",words)):
            require({k for link in links.values() for k in link[key]}==set(items),key)
        if args.export:
            require(args.export.suffix.lower()==".csv" and args.export.resolve()!=args.apk.resolve(),"Use a CSV path")
            with args.export.open("w",encoding="utf-8-sig",newline="") as out:
                fields=["id","module_id","spoken_de","audio_path"]
                writer=csv.DictWriter(out,fieldnames=fields,extrasaction="ignore")
                writer.writeheader()
                writer.writerows(words.values())
        print("OK: 46 tasks, 20 words, 15 topics, 15 practice items")
        if args.built:
            print("Bundled JSON and 20 word WAVs present. Runtime and pronunciation unverified.")
        else:
            print("Reference only. New APK assets and runtime not tested.")


if __name__=="__main__":
    try:
        main()
    except Exception as error:
        print("FAIL:",error,file=sys.stderr)
        sys.exit(1)
