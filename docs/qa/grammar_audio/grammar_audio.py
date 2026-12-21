"""Adly grammar audio. Python 3.10+ and local Piper only for synthesis."""
import argparse
import io
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import wave
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
REFERENCE = HERE / "Adly_04R_audio.json"
BASE = "assets/course/"
BUNDLE = BASE + REFERENCE.name


def require(ok, label):
    if not ok:
        raise ValueError(label)


def load(path):
    return json.loads(path.read_text(encoding="utf-8-sig"))


def entries(spec):
    result = {}
    for rule in spec["rules"]:
        for item in rule["words"] + rule["examples"]:
            path, text = item["path"], item["text_de"]
            require(re.fullmatch(r"audio/(?:grammar/|words/)?[A-Za-z0-9._-]+\.wav", path), path)
            require(text.strip() and result.setdefault(path, text) == text, "Conflicting: " + path)
    return result


def pcm(data, path):
    with wave.open(io.BytesIO(data), "rb") as wav:
        n = wav.getnframes()
        require((wav.getnchannels(), wav.getsampwidth(), wav.getframerate()) == (1, 2, 22050), path)
        frames = wav.readframes(n)
        require(n > 0 and len(frames) == 2 * n and any(frames), "Invalid PCM: " + path)


def verify(apk, built):
    spec = load(REFERENCE)
    with ZipFile(apk) as z:
        def get(name):
            return json.loads(z.read(BASE + name + ".json").decode("utf-8-sig"))
        daily, course = get("Adly_04"), get("Adly_course_ru_de")
        require(spec["daily_version"] == daily["version"], "Daily version mismatch")
        if built:
            require(json.loads(z.read(BUNDLE).decode("utf-8-sig")) == spec, "Bundled map mismatch")
        topics = {r["id"]: r for r in daily["rules"] if r["category"] == "phonetics"}
        require(len(spec["rules"]) == 5 and set(topics) == {r["rule_id"] for r in spec["rules"]}, "Rule IDs")
        for r in spec["rules"]:
            require([e["de"] for e in topics[r["rule_id"]]["examples"]] ==
                    [e["text_de"] for e in r["examples"]], r["rule_id"])
        old = {w["audio_path"]: w["spoken_de"] for w in daily["words"]}
        for m in course["modules"]:
            for task in m["tasks"]:
                if task["type"] == "phonetics":
                    for i, line in enumerate(task["script_de"]):
                        old[f"audio/{task['id']}_{i}.wav"] = line
        data = entries(spec)
        fresh = {p for p in data if p.startswith("audio/grammar/")}
        require(len(data) == 22 and len(fresh) == 7, "Unexpected number of clips")
        for path, text in data.items():
            if path not in fresh:
                require(old.get(path) == text, "Wrong reuse: " + path)
            elif not built:
                continue
            pcm(z.read("assets/" + path), path)
        print("OK: 5 phonetics rules, 13 word buttons, 10 examples.")
        print("Checked 22 WAV files." if built else "Checked 15 reused WAV files. 7 to synthesize.")
        print("Playback, voice quality and UI require separate checks.")


def synthesize(model, piper, assets):
    require(model.is_file() and Path(str(model) + ".json").is_file(), "Need the local model.onnx and model.onnx.json")
    require(assets.is_dir() and (assets / "course" / "Adly_04.json").is_file(), "Check assets directory")
    todo = [(p,t) for p,t in entries(load(REFERENCE)).items() if p.startswith("audio/grammar/")]
    require(len(todo) == 7, "Expected 7 new clips")
    command = [str(piper)] if piper else [sys.executable, "-m", "piper"]
    with tempfile.TemporaryDirectory() as work:
        generated = []
        for path,text in todo:
            target = assets / path
            if target.exists():
                pcm(target.read_bytes(), path)
                print("Kept existing file, verify spoken text:", path, text)
                continue
            out = Path(work) / target.name
            subprocess.run(command + ["-m", str(model.resolve()), "-f", str(out)],
                           input=(text+"\n").encode("utf-8"), check=True,
                           env={**os.environ,"PYTHONUTF8":"1","PYTHONIOENCODING":"utf-8"})
            pcm(out.read_bytes(), path)
            generated.append((out,target))
        for out,target in generated:
            target.parent.mkdir(parents=True,exist_ok=True)
            with target.open("xb") as file:
                file.write(out.read_bytes())
        print("Created", len(generated), "new WAV files. Listen to the result.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    actions = parser.add_subparsers(dest="action",required=True)
    check = actions.add_parser("check")
    check.add_argument("apk", type=Path)
    check.add_argument("--built",action="store_true")
    make = actions.add_parser("synthesize")
    make.add_argument("--model",required=True,type=Path)
    make.add_argument("--piper",type=Path,help="Local Piper executable, otherwise the current Python runs -m piper")
    make.add_argument("--assets",type=Path,default=Path("app/src/main/assets"))
    args=parser.parse_args()
    if args.action=="check":
        verify(args.apk,args.built)
    else:
        synthesize(args.model,args.piper,args.assets)


if __name__=="__main__":
    try:
        main()
    except Exception as exc:
        print("ERROR:",exc,file=sys.stderr)
        sys.exit(1)
