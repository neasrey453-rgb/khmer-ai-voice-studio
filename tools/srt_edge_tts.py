#!/usr/bin/env python3
"""
SRT -> Khmer Audio (100% Free & Unlimited via Microsoft Edge TTS)
Voices:
  - km-KH-PisethNeural  (Male / ប្រុស)
  - km-KH-SreymomNeural (Female / ស្រី)

Usage (PC / Mac / Termux / Google Colab):
  pip install edge-tts
  # Optional (recommended for exact SRT timeline sync): install ffmpeg
  python3 srt_edge_tts.py input.srt -o output.wav -v male --rate +10% --concurrency 5
"""

import argparse
import asyncio
import os
import re
import shutil
import subprocess
import sys
import tempfile
import wave
from dataclasses import dataclass
from typing import List, Tuple

VOICES = {
    "male": "km-KH-PisethNeural",
    "female": "km-KH-SreymomNeural",
    "piseth": "km-KH-PisethNeural",
    "sreymom": "km-KH-SreymomNeural",
}


@dataclass
class Cue:
    index: int
    start_ms: int
    end_ms: int
    text: str


def parse_time_ms(ts: str) -> int:
    m = re.match(r"^(\d{1,2}):(\d{2}):(\d{2})[,.](\d{1,3})$", ts.strip())
    if not m:
        raise ValueError(f"Invalid timestamp: {ts}")
    h, mi, s = int(m.group(1)), int(m.group(2)), int(m.group(3))
    ms = int(m.group(4).ljust(3, "0"))
    return ((h * 3600 + mi * 60 + s) * 1000) + ms


def strip_tags(text: str) -> str:
    text = re.sub(r"\{\\[^}]*\}", "", text)
    text = re.sub(r"<[^>]+>", "", text)
    text = re.sub(r"\s+", " ", text)
    return text.strip()


def parse_srt(raw: str) -> List[Cue]:
    cleaned = raw.lstrip("\ufeff").replace("\r\n", "\n").replace("\r", "\n")
    blocks = re.split(r"\n{2,}", cleaned.strip())
    cues: List[Cue] = []
    for block in blocks:
        lines = [line.rstrip() for line in block.split("\n")]
        t_idx = next((i for i, l in enumerate(lines) if "-->" in l), -1)
        if t_idx == -1:
            continue
        parts = lines[t_idx].split("-->")
        if len(parts) < 2:
            continue
        try:
            start_ms = parse_time_ms(parts[0].strip().split()[0])
            end_ms = parse_time_ms(parts[1].strip().split()[0])
        except (ValueError, IndexError):
            continue
        if end_ms <= start_ms:
            continue
        text = strip_tags(" ".join(lines[t_idx + 1 :]))
        if not text:
            continue
        cues.append(Cue(index=len(cues) + 1, start_ms=start_ms, end_ms=end_ms, text=text))
    cues.sort(key=lambda c: c.start_ms)
    for i, c in enumerate(cues, 1):
        c.index = i
    return cues


def decode_mp3_to_pcm24k(mp3_path: str, wav_path: str) -> Tuple[bytes, int]:
    subprocess.run(
        [
            "ffmpeg",
            "-y",
            "-loglevel",
            "error",
            "-i",
            mp3_path,
            "-ac",
            "1",
            "-ar",
            "24000",
            "-sample_fmt",
            "s16",
            wav_path,
        ],
        check=True,
    )
    with wave.open(wav_path, "rb") as wf:
        frames = wf.readframes(wf.getnframes())
        return frames, wf.getframerate()


def merge_pcm_timeline(
    items: List[Tuple[Cue, bytes]],
    mode: str = "sync",
    gap_ms: int = 200,
    sample_rate: int = 24000,
) -> Tuple[bytes, int]:
    bytes_per_sample = 2  # 16-bit mono
    buf = bytearray()
    cursor_samples = 0
    shifted = 0

    for cue, pcm in items:
        cue_samples = len(pcm) // bytes_per_sample
        if mode == "sync":
            desired = int((cue.start_ms * sample_rate) / 1000)
            if cursor_samples > desired + int(sample_rate * 0.05):
                start_sample = cursor_samples
                shifted += 1
            else:
                start_sample = max(cursor_samples, desired)
        else:
            start_sample = cursor_samples

        if start_sample > cursor_samples:
            silence_samples = start_sample - cursor_samples
            buf.extend(b"\x00" * (silence_samples * bytes_per_sample))
            cursor_samples = start_sample

        buf.extend(pcm)
        cursor_samples += cue_samples
        if mode == "seq" and gap_ms > 0:
            g = int((gap_ms * sample_rate) / 1000)
            buf.extend(b"\x00" * (g * bytes_per_sample))
            cursor_samples += g

    if mode == "sync" and items:
        last_end = int((items[-1][0].end_ms * sample_rate) / 1000)
        if last_end > cursor_samples:
            buf.extend(b"\x00" * ((last_end - cursor_samples) * bytes_per_sample))

    return bytes(buf), shifted


async def synthesize_all(
    cues: List[Cue],
    voice: str,
    rate: str,
    pitch: str,
    concurrency: int,
    tmp_dir: str,
) -> List[Tuple[Cue, str]]:
    try:
        import edge_tts
    except ImportError:
        print("ERROR: edge-tts not installed. Run: pip install edge-tts", file=sys.stderr)
        sys.exit(1)

    sem = asyncio.Semaphore(max(1, concurrency))
    results: List[Tuple[Cue, str]] = [None] * len(cues)  # type: ignore
    done = 0

    async def worker(pos: int, cue: Cue) -> None:
        nonlocal done
        mp3_path = os.path.join(tmp_dir, f"cue_{cue.index:04d}.mp3")
        async with sem:
            last_err = None
            for attempt in range(3):
                try:
                    comm = edge_tts.Communicate(cue.text, voice=voice, rate=rate, pitch=pitch)
                    await comm.save(mp3_path)
                    results[pos] = (cue, mp3_path)
                    break
                except Exception as exc:
                    last_err = exc
                    await asyncio.sleep(0.8 * (attempt + 1))
            else:
                raise RuntimeError(f"Failed cue #{cue.index}: {last_err}")
        done += 1
        print(f"  [{done}/{len(cues)}] cue #{cue.index} OK", flush=True)

    await asyncio.gather(*(worker(i, c) for i, c in enumerate(cues)))
    return results


def main() -> None:
    ap = argparse.ArgumentParser(description="Convert Khmer SRT to audio (Free & Unlimited Edge TTS)")
    ap.add_argument("srt", help="Path to input .srt file")
    ap.add_argument("-o", "--output", default="khmer-srt-output.wav", help="Output audio file (.wav or .mp3)")
    ap.add_argument(
        "-v",
        "--voice",
        default="male",
        help="male (Piseth), female (Sreymom), or full Edge voice name",
    )
    ap.add_argument("--rate", default="+0%", help="Speech rate, e.g. +10%%, +15%%, -5%%")
    ap.add_argument("--pitch", default="+0Hz", help="Speech pitch, e.g. +0Hz, -2Hz")
    ap.add_argument("--mode", choices=["sync", "seq"], default="sync", help="sync to SRT timing or sequential")
    ap.add_argument("--gap-ms", type=int, default=200, help="Gap between cues in seq mode (ms)")
    ap.add_argument("--concurrency", type=int, default=5, help="Parallel Edge TTS requests (default: 5)")
    args = ap.parse_args()

    voice = VOICES.get(args.voice.lower(), args.voice)
    with open(args.srt, "r", encoding="utf-8-sig") as f:
        cues = parse_srt(f.read())
    if not cues:
        print("ERROR: No valid SRT cues found.", file=sys.stderr)
        sys.exit(1)

    has_ffmpeg = shutil.which("ffmpeg") is not None
    print(f"Parsed {len(cues)} cues | voice={voice} | rate={args.rate} | mode={args.mode} | ffmpeg={has_ffmpeg}")

    with tempfile.TemporaryDirectory(prefix="km_edge_srt_") as tmp:
        pairs = asyncio.run(
            synthesize_all(cues, voice=voice, rate=args.rate, pitch=args.pitch, concurrency=args.concurrency, tmp_dir=tmp)
        )

        if has_ffmpeg and args.output.lower().endswith(".wav"):
            pcm_items: List[Tuple[Cue, bytes]] = []
            for cue, mp3_path in pairs:
                wav_path = mp3_path.replace(".mp3", ".wav")
                pcm, sr = decode_mp3_to_pcm24k(mp3_path, wav_path)
                pcm_items.append((cue, pcm))
            merged, shifted = merge_pcm_timeline(pcm_items, mode=args.mode, gap_ms=args.gap_ms, sample_rate=24000)
            with wave.open(args.output, "wb") as wf:
                wf.setnchannels(1)
                wf.setsampwidth(2)
                wf.setframerate(24000)
                wf.writeframes(merged)
            dur_s = len(merged) / (24000 * 2)
            print(f"DONE: {args.output} ({dur_s:.1f}s, shifted cues={shifted})")
        else:
            # No ffmpeg fallback: binary-concat MP3 frames directly (sequential)
            out_path = args.output if args.output.lower().endswith(".mp3") else os.path.splitext(args.output)[0] + ".mp3"
            with open(out_path, "wb") as out:
                for _, mp3_path in pairs:
                    with open(mp3_path, "rb") as src:
                        out.write(src.read())
            note = " (install ffmpeg for exact SRT timeline WAV sync)" if not has_ffmpeg else ""
            print(f"DONE: {out_path}{note}")


if __name__ == "__main__":
    main()
