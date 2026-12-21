"""Run from the project root with the local ADLY-03 Piper 1.9.2 environment.

Use --verify to reproduce the recordings in memory and compare them to assets.
"""
import csv
import io
import re
import sys
import unicodedata
import wave
from pathlib import Path

import numpy as np
import onnxruntime as ort

sys.path.insert(0, ".cache/tts")
from piper_tts import PiperVoice, SynthesisConfig


def load(name):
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
            # Compound words that eSpeak reads as "tea-m" and the weekday Montag.
            ipa = ipa.replace("ɡˈaɾtɛntˌeːɑːm", "ɡˈaɾtəntˌiːm").replace("mˈɔntaɡˌɛʃtɛndɜ", "mɔntˈɑːʒəʃtˌɛndɜ")
            # Keep the decomposed palatal fricative used by the German eSpeak frontend.
            ipa = unicodedata.normalize("NFD", ipa)
            result.append(re.findall("aɪ|aʊ|.", ipa))
        return result

    voice.phonemize = phonemes
    return voice


def main():
    ort.set_seed(601)
    voices = {key: load(name) for key, name in zip("AB", ["thorsten", "kerstin"])}
    retake = load("kerstin")
    root = Path("app/src/main/assets")
    frames = ["path,frames"]
    with Path("docs/qa/ADLY_06_AUDIO.csv").open(encoding="utf-8-sig", newline="") as file:
        rows = list(csv.DictReader(file))
    for row in rows:
        path = row["path"]
        if not re.fullmatch(r"audio/(?:[AB][21]\.[\w.]+|words/[ab][21]_\w+|grammar/[ab][21]_\w+)\.wav", path):
            raise ValueError(path)
        key = row["speaker"]
        alternate = path in {"audio/A2.check.garten_0.wav", "audio/B1.check.werkstatt_0.wav"}
        if "--retakes" in sys.argv and not alternate:
            with wave.open(str(root / path), "rb") as wav:
                frames.append(f"{path},{wav.getnframes()}")
            continue
        voice = retake if alternate else voices[key]
        text = row["spoken_de"]
        if text[-1] not in ".?!":
            text += "."
        config = SynthesisConfig(length_scale=1.15 if " " not in text else 1.08, volume=0.83)
        lines = voice.phonemize(text)
        unknown = {c for line in lines for c in line if c not in voice.config.phoneme_id_map}
        print(path, key, " ".join("".join(line) for line in lines), unknown or "")
        if "--inspect" in sys.argv:
            continue
        if unknown:
            raise ValueError(unknown)
        # Keep sentence boundaries audible even when the engine emits no trailing pause.
        chunks = [c.audio_int16_array for c in voice.synthesize(text, config)]
        pause = np.zeros(4400, dtype="<i2")
        speech = np.concatenate([chunks[0]] + [x for c in chunks[1:] for x in (pause, c)])
        signal = np.flatnonzero(abs(speech) > 450)
        assert len(signal) > 100
        speech = speech[max(0, signal[0] - 1400):signal[-1] + 2300]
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
        manifest = Path("app/src/androidTest/assets/adly06-audio-frames.csv")
        data = ("\n".join(frames) + "\n").encode("utf-8")
        if "--verify" in sys.argv:
            if manifest.read_bytes() != data:
                raise ValueError(f"Different frame counts: {manifest}")
        else:
            manifest.write_bytes(data)


if __name__ == "__main__":
    main()
