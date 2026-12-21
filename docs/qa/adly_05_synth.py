"""Run from the project root with the local ADLY-03 Piper 1.9.2 environment.

Use --verify to reproduce the recordings in memory and compare them to assets.
"""
import csv
import io
import json
import re
import sys
import unicodedata
import wave
from pathlib import Path

import numpy as np
import onnxruntime as ort

sys.path.insert(0, ".cache/tts")
from piper_tts import PiperVoice, SynthesisConfig


def load(name, *, retake=False):
    voice = PiperVoice.load(f".cache/de_DE-{name}-medium.onnx")
    espeak = voice.phonemize

    def phonemes(text):
        result = []
        for line in espeak(text):
            ipa = unicodedata.normalize("NFC", "".join(line))
            ipa = ipa.replace("hˈalp", "hˈɑlp").replace("bˈeːn", "bˈɛn").replace("mˈiːrɑː", "mˈiːʁa")
            ipa = ipa.replace("lˈiːnɑː", "lˈiːna")
            ipa = ipa.replace("hˈalsçmɜtsən", "hˈalsʃmˌɛɾtsən").replace("ɡərˈɑdeːˌaʊs", "ɡəʁˌaːdəˈaʊs")
            ipa = ipa.replace("bˈʊxkluːp", "bˈuːxklʊp").replace("kˈʊɐzə", "kˈʊɐsə")
            if retake:
                ipa = ipa.replace("hˈalsʃ", "hˈɑlˌsʃ").replace("tsˈyːɡə!", "tsˈyːɡˌə!")
            elif text in ("halb acht.", "halb neun."):
                ipa = ipa.replace("hˈɑlp", "hˈalˌp")
            if text == "Bruder.":
                ipa = ipa.replace("br", "bɾ")
            # Keep the decomposed palatal fricative used by the German eSpeak frontend.
            ipa = unicodedata.normalize("NFD", ipa)
            result.append(re.findall("aɪ|aʊ|.", ipa))
        return result

    voice.phonemize = phonemes
    return voice


def main():
    ort.set_seed(501)
    voices = {key: load(name) for key, name in zip("AB", ["thorsten", "kerstin"])}
    # Retakes use fresh sessions. Keep the original
    # draws in the main session so subsequent clips use the same noise sequence.
    clock_voice = load("kerstin", retake=True)
    consonant_voice = load("kerstin", retake=True)
    root = Path("app/src/main/assets")
    pack = json.loads((root / "course/Adly_05.json").read_text(encoding="utf-8-sig"))
    sounds = {line["path"] for row in pack["pronunciation"] for line in row["words"] + row["examples"]}
    frames = ["path,frames"]
    with Path("docs/qa/ADLY_05_AUDIO.csv").open(encoding="utf-8-sig", newline="") as file:
        rows = list(csv.DictReader(file))
    for row in rows:
        if "--clock" in sys.argv and row["spoken_de"] not in ("halb acht", "halb neun"):
            with wave.open(str(root / row["path"]), "rb") as wav:
                frames.append(f"{row['path']},{wav.getnframes()}")
            continue
        path = row["path"]
        if not re.fullmatch(r"audio/(?:A1\.[\w.]+|words/a1_\w+|grammar/(?:sound_\w+|zum))\.wav", path):
            raise ValueError(path)
        key = "B" if path in sounds or row["role"] != "lesson" else row["speaker"]
        voice = voices[key]
        text = row["spoken_de"]
        if text[-1] not in ".?!":
            text += "."
        # A stronger isolated consonant release helps distinguish these very short words.
        text = {"Milch.": "Milch?", "Züge.": "Züge!", "rechts.": "rechts?"}.get(text, text)
        config = SynthesisConfig(length_scale=1.15 if " " not in text else 1.08, volume=0.83)
        clock = text in ("halb acht.", "halb neun.")
        if clock or text == "Züge!" or "Halsschmerzen" in text:
            if "--inspect" not in sys.argv and "--clock" not in sys.argv:
                list(voice.synthesize(text, config))
            voice = clock_voice if clock else consonant_voice
        lines = voice.phonemize(text)
        unknown = {c for line in lines for c in line if c not in voice.config.phoneme_id_map}
        print(path, key, " ".join("".join(line) for line in lines), unknown or "")
        if "--inspect" in sys.argv:
            continue
        if unknown:
            raise ValueError(unknown)
        speech = np.concatenate([chunk.audio_int16_array for chunk in voice.synthesize(text, config)])
        signal = np.flatnonzero(abs(speech) > 450)
        assert len(signal) > 100
        speech = speech[max(0, signal[0] - 1400):signal[-1] + 2300]
        if text == "Heute?":
            # Make the rise on the final syllable audible in the one-word question.
            positions = np.cumsum(np.linspace(0, 1, len(speech)) ** 3 * 0.48 + 1) - 1
            speech = np.interp(positions[positions < len(speech)], np.arange(len(speech)), speech).astype("<i2")
        dest = root / path
        buffer = io.BytesIO()
        with wave.open(buffer, "wb") as out:
            out.setparams((1, 2, 22050, 0, "NONE", ""))
            out.writeframes(speech.tobytes() + bytes(4600))
        if "--verify" in sys.argv:
            if dest.read_bytes() != buffer.getvalue():
                raise ValueError(f"Different recording: {path}")
        else:
            dest.parent.mkdir(exist_ok=True)
            if not dest.exists() or dest.read_bytes() != buffer.getvalue():
                dest.write_bytes(buffer.getvalue())
        frames.append(f"{path},{len(speech) + 2300}")
    if "--inspect" not in sys.argv:
        manifest = Path("app/src/androidTest/assets/adly05-audio-frames.csv")
        data = ("\n".join(frames) + "\n").encode("utf-8")
        if "--verify" in sys.argv:
            if manifest.read_bytes() != data:
                raise ValueError(f"Different frame counts: {manifest}")
        else:
            manifest.write_bytes(data)


if __name__ == "__main__":
    main()
