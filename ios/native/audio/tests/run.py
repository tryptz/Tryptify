#!/usr/bin/env python3
"""Holds the readers and decoders in ios/native/audio to ffmpeg's.

  ios/native/audio/tests/run.py [work dir]

Needs ffmpeg, ffprobe, numpy and a C++ compiler. Each file is made with
ffmpeg, read by tests/tool.cpp as the phone would, and compared: lossless to
the bit, MP3 and Vorbis to ffmpeg's own output, and for what AudioToolbox
decodes on a phone, the packets it is given.
"""
import os
import re
import subprocess
import sys
import tempfile

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
WORK = sys.argv[1] if len(sys.argv) > 1 else tempfile.mkdtemp()
os.makedirs(WORK, exist_ok=True)
TOOL = os.path.join(WORK, "bin", "tool")
failed = []


def sh(*args):
    return subprocess.run(args, check=True, stdout=subprocess.PIPE, stderr=subprocess.PIPE).stdout


def ff(*args):
    sh("ffmpeg", "-y", "-v", "error", *[str(a) for a in args])


def path(name):
    return os.path.join(WORK, name)


def tool(name, *args):
    r = subprocess.run([TOOL, name if os.path.isabs(name) else path(name), *[str(a) for a in args]],
                       stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
    return r.stdout + r.stderr


def check(what, ok, note=""):
    print(("ok    " if ok else "FAIL  ") + what + ("  " + note if note else ""))
    if not ok:
        failed.append(what)


def pcm(name, text):
    channels = int(re.search(r"channels=(\d+)", text).group(1))
    kind = np.float32 if "float=1" in text else np.int16
    a = np.fromfile(path(name), kind).reshape(-1, channels)
    return a.astype(np.float64) / (1 if kind is np.float32 else 32768)


def decode(name, *args):
    text = tool(name, "--out", path("out.pcm"), *args)
    if "format " not in text:
        return None, text
    return pcm("out.pcm", text), text


def reference(name, channels, extra=()):
    ff("-i", path(name), *extra, "-f", "f64le", path("ref.f64"))
    return np.fromfile(path("ref.f64"), np.float64).reshape(-1, channels)


def song(rate, channels, seconds, fmt):
    """A source to encode: tones, noise and a few hard edges, different in every channel."""
    n = int(rate * seconds)
    t = np.arange(n) / rate
    rng = np.random.default_rng(rate + channels)
    a = np.stack([0.4 * np.sin(2 * np.pi * (220 + 110 * c) * t) + 0.2 * np.sin(2 * np.pi * 3000 * t * (1 + c / 9)) +
                  0.05 * rng.standard_normal(n) for c in range(channels)], 1)
    a[n // 3: n // 3 + 200] = 0.9
    bits = {"s16": 16, "s24": 24, "s32": 32}[fmt]
    q = np.clip(np.round(a * 2 ** (bits - 1)), -2 ** (bits - 1), 2 ** (bits - 1) - 1).astype(np.int64)
    if fmt == "s16":
        q.astype("<i2").tofile(path("src.raw"))
        codec, raw = "pcm_s16le", "s16le"
    else:
        (q << (32 - bits)).astype("<i4").tofile(path("src.raw"))
        codec, raw = "pcm_s24le" if fmt == "s24" else "pcm_s32le", "s32le"
    name = f"src_{rate}_{channels}_{fmt}.wav"
    layout = {1: "mono", 2: "stereo", 6: "5.1", 8: "7.1"}[channels]
    ff("-f", raw, "-ar", rate, "-ac", channels, "-channel_layout", layout, "-i", path("src.raw"), "-c:a", codec, path(name))
    return name, q / 2.0 ** (bits - 1)


def same(a, b, tolerance):
    if a is None or a.shape != b.shape:
        return False, "shape " + str(None if a is None else a.shape) + " for " + str(b.shape)
    worst = float(np.abs(a - b).max()) if len(a) else 0.0
    return worst <= tolerance, f"worst {worst:.2e}"


def exact(what, name, want, tolerance=0.0, ways=((), ("--chunk", 777), ("--remote",), ("--stream",)), seek_ways=((), ("--remote",))):
    for way in ways:
        got, text = decode(name, *way)
        ok, note = same(got, want, tolerance)
        if "stuck" in text or "failed" in text or "Sanitizer" in text:
            ok, note = False, text[-300:]
        check(f"{what} {' '.join(map(str, way))}", ok, note)
    rate = int(re.search(r"rate=(\d+)", text).group(1))
    seconds = len(want) / rate
    for us in (0, 1, 1234567, int(seconds * 0.71e6), int(seconds * 1e6) - 30000, int(seconds * 0.05e6)):
        for way in seek_ways:
            got, text = decode(name, "--seek", us, *way)
            frame = int(us * rate / 1e6 + 0.5)
            part = want[frame:frame + 20000]
            n = min(len(part), len(got) if got is not None else 0)
            ok, note = same(got, part, tolerance) if tolerance == 0 or got is None or len(got) != len(part) else (
                float(np.abs(got[300:] - part[300:]).max() if n > 300 else 0) <= tolerance, f"worst {np.abs(got - part).max():.2e}")
            if "stuck" in text or "failed" in text or "Sanitizer" in text:
                ok, note = False, text[-300:]
            if not ok:
                check(f"{what} seek {us} {' '.join(way)}", False, note)
                return
    check(f"{what} seeks", True)


def packets(what, name, *args, slack_us=1, header=0):
    """The packets a phone's AudioToolbox would be given, against ffprobe's."""
    text = tool(name, "--packets", *args)
    mine = [l.split() for l in text.splitlines()]
    probe = sh("ffprobe", "-v", "error", "-select_streams", "a:0", "-show_entries", "packet=pts_time,size", "-of", "csv=p=0", path(name)).decode()
    theirs = [l.split(",") for l in probe.split()]
    ok = len(mine) == len(theirs) and all(len(m) == 3 for m in mine)
    note = f"{len(mine)} packets, ffprobe {len(theirs)}"
    if ok:
        # A transport stream's clock starts anywhere; ours at its first sound.
        first = float(theirs[0][0]) * 1e6 if name.endswith(".ts") else 0
        for i, (m, t) in enumerate(zip(mine, theirs)):
            if int(m[1]) + header != int(t[1]) or (t[0] != "N/A" and abs(int(m[0]) + first - float(t[0]) * 1e6) > slack_us):
                ok, note = False, f"packet {i}: {m} for {t}"
                break
    else:
        note += " " + text[-200:]
    check(what, ok, note)


def length(what, name, want, *args, within=0):
    got, text = decode(name, *args)
    n = 0 if got is None else len(got)
    check(what, abs(n - want) <= within and "Sanitizer" not in text and "stuck" not in text, f"{n} frames for {want} " + (text[-200:] if got is None else ""))


def main():
    subprocess.run([os.path.join(HERE, "build.sh"), path("bin")], check=True)
    print("-- the output's ring and resampler")
    sh(os.environ.get("CXX", "clang++"), "-std=c++17", "-O2", os.path.join(HERE, "voice_test.cpp"), os.path.join(HERE, "..", "voice.cpp"), "-o", path("voice"), "-lpthread")
    r = subprocess.run([path("voice")], stdout=subprocess.PIPE, text=True)
    check("voice", r.returncode == 0, "\n".join(l for l in r.stdout.splitlines() if not l.startswith("ok")))
    print("-- samples as they are")
    for rate, channels, fmt in ((44100, 2, "s16"), (96000, 2, "s24"), (48000, 6, "s32"), (8000, 1, "s16")):
        name, want = song(rate, channels, 4, fmt)
        exact(f"wav {rate} {channels} {fmt}", name, want, 1e-7 if fmt == "s32" else 0)
    name, want = song(44100, 2, 4, "s16")
    s24, want24 = song(96000, 2, 4, "s24")
    for out, args in (("a.aiff", ("-c:a", "pcm_s16be")), ("b.aifc", ("-c:a", "pcm_s16le", "-f", "aiff")), ("rf64.wav", ("-rf64", "always"))):
        ff("-i", path(name), *args, path(out))
        exact(out, out, want)
    for out, args in (("c.aiff", ("-c:a", "pcm_s24be")), ("f32.wav", ("-c:a", "pcm_f32le")), ("f64.wav", ("-c:a", "pcm_f64le")), ("f.aifc", ("-c:a", "pcm_f32be", "-f", "aiff"))):
        ff("-i", path(s24), *args, path(out))
        exact(out, out, want24)
    for law in ("alaw", "mulaw"):
        ff("-i", path(name), "-c:a", "pcm_" + law, path(law + ".wav"))
        exact(law, law + ".wav", reference(law + ".wav", 2))
    ff("-i", path(name), "-c:a", "pcm_u8", path("u8.wav"))
    exact("8-bit wav", "u8.wav", reference("u8.wav", 2))

    print("-- FLAC")
    for rate, channels, fmt, args in ((44100, 2, "s16", ()), (44100, 2, "s16", ("-compression_level", 12)), (44100, 2, "s16", ("-compression_level", 0)),
                                      (96000, 2, "s24", ()), (192000, 2, "s24", ("-compression_level", 12)), (48000, 6, "s24", ()), (48000, 8, "s16", ()),
                                      (8000, 1, "s16", ()), (48000, 2, "s32", ("-strict", "experimental"))):
        name, want = song(rate, channels, 5, fmt)
        ff("-i", path(name), "-c:a", "flac", *args, path("x.flac"))
        exact(f"flac {rate} {channels} {fmt} {args}", "x.flac", want, 1e-7 if fmt == "s32" else 0)
    name, want = song(44100, 2, 5, "s16")
    # A cover of some megabytes before the sound.
    ff("-i", path(name), "-c:a", "flac", path("x.flac"))
    whole = open(path("x.flac"), "rb").read()
    cover = bytes(range(256)) * 12000
    open(path("cover.flac"), "wb").write(whole[:42] + bytes([6]) + len(cover).to_bytes(3, "big") + cover + whole[42:])
    exact("flac with a large cover", "cover.flac", want)
    for out in ("f.ogg", "f.mka", "f.mp4"):
        ff("-i", path(name), "-c:a", "flac", "-strict", "experimental", path(out))
        exact("flac in " + out, out, want, ways=((), ("--chunk", 777), ("--remote",)))
    ff("-i", path(name), "-c:a", "flac", "-strict", "experimental", "-movflags", "frag_keyframe+empty_moov+default_base_moof", "-frag_duration", 500000, path("frag.mp4"))
    exact("flac in fragments", "frag.mp4", want)
    ff("-i", path(name), "-c:a", "flac", "-strict", "experimental", "-movflags", "+faststart", path("fast.mp4"))
    exact("flac, moov first", "fast.mp4", want)

    print("-- raw sound in containers")
    for out, args in (("p.mov", ("-c:a", "pcm_s16le")), ("p24.mov", ("-c:a", "pcm_s24be")), ("p.mka", ("-c:a", "pcm_s16le")), ("p.mp4", ("-c:a", "pcm_s16le"))):
        ff("-i", path(name), *args, path(out))
        exact(out, out, want, ways=((), ("--remote",)))
    check("an index at the end cannot be streamed", "failed the stream cannot be gone back in" in tool("p.mov", "--stream"))

    print("-- MP3")
    for args in (("-b:a", "128k"), ("-q:a", 2), ("-b:a", "320k", "-ac", 1), ("-ar", 22050, "-b:a", "64k"), ("-write_xing", 0, "-b:a", "192k")):
        ff("-i", path(name), "-c:a", "libmp3lame", *args, path("x.mp3"))
        channels = 1 if "-ac" in args else 2
        want_mp3 = reference("x.mp3", channels)
        # A table of a hundred places is all a stream of changing bitrate has.
        exact(f"mp3 {args}", "x.mp3", want_mp3, 2e-4, seek_ways=((),) if "-q:a" in args else ((), ("--remote",)))
        if "-write_xing" not in args and "-ar" not in args:
            check(f"mp3 {args} is as long as its source", len(want_mp3) == len(want), f"{len(want_mp3)}")
    ff("-i", path(name), "-c:a", "mp2", path("x.mp2"))
    got, text = decode("x.mp2")
    want_mp2 = reference("x.mp2", 2)
    ok, note = same(None if got is None else np.clip(got, -1, 1), want_mp2, 2e-4)
    check("mp2", ok, note)

    print("-- Vorbis")
    for channels, fmt in ((2, "s16"), (6, "s24"), (1, "s16")):
        v, _ = song(48000, channels, 5, fmt)
        ff("-i", path(v), "-c:a", "libvorbis", "-q:a", 6, path("x.ogg"))
        exact(f"vorbis {channels}", "x.ogg", reference("x.ogg", channels), 2e-4)
        ff("-i", path("x.ogg"), "-c", "copy", path("v.mka"))
        got, text = decode("v.mka")
        whole = reference("x.ogg", channels)
        n = min(len(whole), 0 if got is None else len(got))
        check(f"vorbis {channels} in Matroska", n > len(whole) - 2100 and np.abs(got[:n] - whole[:n]).max() < 2e-4, f"{n} of {len(whole)}")

    print("-- what AudioToolbox decodes: its packets, and how long the sound is")
    long_name, long_want = song(44100, 2, 12, "s16")
    n48 = int(round(len(long_want) * 48000 / 44100))
    for out, args in (("a.m4a", ("-c:a", "aac")), ("a.mka", ("-c:a", "aac")), ("l.m4a", ("-c:a", "alac")), ("a.aac", ("-c:a", "aac")),
                      ("o.opus", ("-c:a", "libopus")), ("o60.opus", ("-c:a", "libopus", "-frame_duration", 60)), ("o.webm", ("-c:a", "libopus")), ("o.mp4", ("-c:a", "libopus")),
                      ("d.ac3", ("-c:a", "ac3")), ("d.eac3", ("-c:a", "eac3")), ("d.mp4", ("-c:a", "ac3")), ("e.mp4", ("-c:a", "eac3")),
                      ("m.mka", ("-c:a", "libmp3lame")), ("m.mp4", ("-c:a", "libmp3lame")),
                      ("a.ts", ("-c:a", "aac")), ("m.ts", ("-c:a", "libmp3lame")), ("e.ts", ("-c:a", "eac3"))):
        ff("-i", path(long_name), *args, path(out))
        slack = 1100 if out.endswith((".mka", ".webm")) else 7000 if out.endswith((".ts", ".aac", "opus", "3")) else 1000
        # ffprobe counts ADTS's own header; AudioToolbox is not given it.
        header = 7 if out in ("a.aac", "a.ts") else 0
        # ffprobe adds up rounded microseconds of a raw stream; ours are the frames'.
        packets(out, out, slack_us=slack, header=header)
        packets(out + " remote", out, "--remote", "--chunk", 5000, slack_us=slack, header=header)
    for out, want_frames, within in (("a.m4a", len(long_want), 0), ("l.m4a", len(long_want), 0), ("o.opus", n48, 0), ("o60.opus", n48, 0), ("o.mp4", n48, 1), ("o.webm", n48, 60)):
        length(out + " is heard whole", out, want_frames, within=within)
        for us in (1000000, 7654321, 11900000):
            text = tool(out, "--seek", us)
            m = re.search(r"got (\d+) frames (\d+)", text)
            check(f"{out} seek {us}", bool(m) and abs(int(m.group(1)) - us) < 23 and int(m.group(2)) == min(20000, max(0, want_frames - int(us * (n48 if want_frames == n48 else len(long_want)) / 12e6 + 0.5))) or
                  (bool(m) and out == "o.webm" and abs(int(m.group(2)) - min(20000, 4800)) < 100), text[-200:].replace("\n", " "))

    print("-- a stream in segments")
    ff("-i", path(long_name), "-c:a", "aac", "-f", "dash", "-seg_duration", 2, "-use_template", 1, "-use_timeline", 0,
       "-init_seg_name", "init.m4s", "-media_seg_name", "seg$Number$.m4s", path("s.mpd"))
    parts = [path(f"seg{i}.m4s") for i in range(1, 20) if os.path.exists(path(f"seg{i}.m4s"))]
    text = tool("init.m4s", "--segments", *parts)
    m = re.search(r"frames (\d+)", text)
    check("dash aac", bool(m) and 0 <= int(m.group(1)) - len(long_want) < 1024, text[-200:])
    ff("-i", path(long_name), "-c:a", "aac", "-f", "hls", "-hls_time", 2, "-hls_list_size", 0, "-hls_segment_filename", path("h%d.ts"), path("s.m3u8"))
    text = tool("h0.ts", "--segments", *[path(f"h{i}.ts") for i in range(1, 6)])
    m = re.search(r"frames (\d+)", text)
    check("hls ts", bool(m) and 0 <= int(m.group(1)) - len(long_want) < 3000, text[-200:])

    print("-- radio")
    ff("-i", path(long_name), "-c:a", "libmp3lame", "-b:a", "128k", "-write_xing", 0, "-id3v2_version", 0, path("r.mp3"))
    raw = open(path("r.mp3"), "rb").read()[701:]
    out = bytearray()
    for i in range(0, len(raw), 8192):
        out += raw[i:i + 8192]
        if len(raw) - i < 8192:
            break
        note = b"StreamTitle='Some One - It's a song';" if i == 16384 else b""
        note += b"\0" * (-len(note) % 16)
        out += bytes([len(note) // 16]) + note
    open(path("icy.mp3"), "wb").write(out)
    text = tool("icy.mp3", "--stream", "--icy", 8192, "--chunk", 1400)
    m = re.search(r"frames (\d+)", text)
    check("icy mp3", "title=Some One - It's a song" in text and bool(m) and int(m.group(1)) > len(long_want) - 4000, text[-300:])
    one, two = path("one.ogg"), path("two.ogg")
    a, wa = song(44100, 2, 4, "s16")
    ff("-i", path(a), "-c:a", "libvorbis", "-metadata", "title=First", "-metadata", "artist=A", one)
    b, wb = song(48000, 2, 5, "s16")
    ff("-i", path(b), "-c:a", "libvorbis", "-metadata", "title=Second", two)
    open(path("chain.ogg"), "wb").write(open(one, "rb").read() + open(two, "rb").read())
    for way in (("--stream",), ()):
        text = tool("chain.ogg", *way)
        m = re.search(r"frames (\d+)", text)
        check("chained vorbis " + " ".join(way), "title=First artist=A" in text and "title=Second" in text and "rate=48000" in text and bool(m) and abs(int(m.group(1)) - len(wa) - len(wb)) < 3000, text[-400:])

    print("-- E-AC-3's own frames")
    text = tool("e.mp4", "--tap")
    m = re.search(r"taps (\d+)", text)
    check("tap", bool(m) and int(m.group(1)) == len(sh("ffprobe", "-v", "error", "-show_entries", "packet=size", "-of", "csv=p=0", path("e.mp4")).split()), text[-300:])

    print("-- broken files say so")
    whole = open(path("fast.mp4"), "rb").read()
    rng = np.random.default_rng(5)
    for name in ("fast.mp4", "frag.mp4", "x.flac", "x.mp3", "x.ogg", "f.mka", "a.ts", "e.ts", "o.webm", "c.aiff", "f32.wav", "a.m4a", "d.eac3"):
        whole = open(path(name), "rb").read()
        bad = ""
        for i in range(40):
            b = bytearray(whole)
            for at in rng.integers(0, min(len(b), 4000 if i % 2 else len(b)), 12):
                b[at] = rng.integers(0, 256)
            if i % 5 == 0:
                b = b[:int(rng.integers(1, len(b)))]
            open(path("bad"), "wb").write(b)
            for way in ((), ("--stream",), ("--seek", 2000000)):
                try:
                    r = subprocess.run([TOOL, path("bad"), *map(str, way)], stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=20)
                except subprocess.TimeoutExpired:
                    bad = f"hangs {i} {way}"
                    open(path("hang_" + name), "wb").write(b)
                    break
                if r.returncode not in (0, 1) or b"Sanitizer" in r.stderr or b"runtime error" in r.stderr:
                    bad = f"{i} {way} " + r.stderr.decode()[:600]
                    open(path("crash_" + name), "wb").write(b)
                    break
            if bad:
                break
        check("damaged " + name, not bad, bad)

    print(f"\n{len(failed)} failed" + "".join("\n  " + f for f in failed))
    sys.exit(1 if failed else 0)


main()
