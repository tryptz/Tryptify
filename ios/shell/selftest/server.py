#!/usr/bin/env python3
"""The server the self-test asks (simulator.sh): one folder over http, with
byte ranges, as a music server gives them, and a TrypT HiFi server of tones.
Writes its address on the first line and serves until it is stopped.

The TrypT HiFi half answers for TIDAL (/search/, /track/) and Qobuz
(/api/get-music, /api/download-music) as the real one does, slowly, as the
real one is. Every number means a song on both services, another tone on
each, so an app that asks the wrong service, or plays the wrong answer, is
heard. SongChecks.kt knows the tones by the same rule (tone()).

    server.py <folder>
"""
import base64
import http.server
import json
import math
import os
import re
import struct
import sys
import time
import urllib.parse

ROOT = os.path.abspath(sys.argv[1])


SERVED = {"tidal": range(5001, 5007), "qobuz": range(6001, 6005)}
DASH = (5005, 5006)  # songs/dash: TIDAL's way with its best quality


def tone(service, number):
    """Hertz: 50 apart, TIDAL's from 300 and Qobuz's from 1000."""
    return (300 if service == "tidal" else 1000) + 50 * (number % 100)


def wav(hertz, seconds=20, rate=44100):
    """The tone, in stereo. A second of it, over and over: every tone is a whole number of Hertz."""
    one = b"".join(struct.pack("<hh", v, v) for v in (int(8000 * math.sin(2 * math.pi * hertz * i / rate)) for i in range(rate)))
    data = one * seconds
    return b"RIFF" + struct.pack("<I", 36 + len(data)) + b"WAVEfmt " + struct.pack("<IHHIIHH", 16, 1, 2, rate, rate * 4, 4, 16) \
        + b"data" + struct.pack("<I", len(data)) + data


def frames():
    """The MP3 song without its tags and its first frame (which says how long it is): sound that can go round and round."""
    with open(os.path.join(ROOT, "mp3.mp3"), "rb") as f:
        song = f.read()
    at = 10 + sum((b & 0x7F) << s for b, s in zip(song[6:10], (21, 14, 7, 0))) if song[:3] == b"ID3" else 0
    whole = []
    while at + 4 <= len(song) and song[at] == 0xFF and song[at + 1] >> 1 == 0x7D:  # MPEG-1, layer 3
        kbit = (0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)[song[at + 2] >> 4]
        size = 144000 * kbit // (44100, 48000, 32000)[song[at + 2] >> 2 & 3] + (song[at + 2] >> 1 & 1)
        whole.append(song[at:at + size])
        at += size
    return whole[1:]


ON_AIR = 8  # seconds of sound, and the station hangs up: whoever listens must come back


def station(icy):
    """Live radio, as it comes: some of it at once, the rest in its own time. With [icy], titles lie in the sound."""
    sound = frames()
    each = 1152 / 44100
    every, since = 8192, 0
    began = time.monotonic()
    for n in range(int(ON_AIR / each)):
        time.sleep(max(0, began + n * each - 4 - time.monotonic()))
        frame = sound[n % len(sound)]
        if not icy:
            yield frame
            continue
        while since + len(frame) >= every:
            cut = every - since
            words = b"StreamTitle='TrypT tones - On air';"
            words += bytes(-len(words) % 16)
            yield frame[:cut] + bytes([len(words) // 16]) + words
            frame, since = frame[cut:], 0
        since += len(frame)
        yield frame


def title(service, number):
    return f"Tone {service} {number}"


def trypt_hifi(path, query, base):
    """The answer to one of TrypT HiFi's routes: (type, bytes), or None when it is not one."""
    number = int(query.get("id") or query.get("track_id") or query.get("eid") or 0)

    def answer(value):
        time.sleep(0.3)
        return "application/json", json.dumps(value).encode()

    if path == "/search/":
        return answer({"version": "2.0", "data": {"items": [
            {"id": n, "title": title("tidal", n), "duration": 20, "artist": {"id": 1, "name": "TrypT tones"},
             "album": {"id": 50, "title": "Tones"}, "audioQuality": "LOSSLESS"} for n in SERVED["tidal"]]}})
    if path == "/info/":
        return answer({"version": "2.0", "data": {"id": number, "title": title("tidal", number), "duration": 20}})
    if path == "/track/":
        if number in DASH:
            with open(os.path.join(ROOT, "dash", str(number), "manifest.mpd"), encoding="utf-8") as f:
                manifest = f.read().replace("BASE", f"{base}/dash/{number}")
            kind = "application/dash+xml"
        else:
            manifest = json.dumps({"mimeType": "audio/flac", "codecs": "flac", "urls": [f"{base}/api/file?svc=tidal&eid={number}&hmac=a-b_c"]})
            kind = "application/vnd.tidal.bts"
        return answer({"version": "2.0", "data": {"manifest": base64.b64encode(manifest.encode()).decode(), "manifestMimeType": kind}})
    if path == "/api/get-music":
        return answer({"success": True, "data": {"query": query.get("q"), "tracks": {"limit": 10, "offset": 0, "total": 4, "items": [
            {"id": n, "title": title("qobuz", n), "duration": 20, "performer": {"id": 2, "name": "TrypT tones"},
             "album": {"id": "tones", "qobuz_id": 60, "title": "Tones"}} for n in SERVED["qobuz"]]}}})
    if path == "/api/download-music":
        return answer({"success": True, "data": {"url": f"/api/file?svc=qobuz&eid={number}&hmac=a-b_c"}})
    if path == "/api/file":
        time.sleep(0.8)
        return "audio/wav", wav(tone(query["svc"], number))
    if path.startswith("/dash/"):
        file = os.path.normpath(os.path.join(ROOT, path[1:]))
        if file.startswith(os.path.join(ROOT, "dash") + os.sep) and os.path.isfile(file):
            time.sleep(0.2)
            with open(file, "rb") as f:
                return "audio/mp4", f.read()
    return None


class Handler(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def do_HEAD(self):
        self.do_GET()

    def on_air(self, icy):
        self.close_connection = True
        self.send_response(200)
        self.send_header("Content-Type", "audio/mpeg")
        self.send_header("Connection", "close")
        if icy:
            self.send_header("icy-name", "Self-test icy")
            self.send_header("icy-metaint", "8192")
        self.end_headers()
        try:
            for some in station(icy):
                self.wfile.write(some)
        except OSError:
            pass  # the listener went elsewhere

    def do_GET(self):
        asked = urllib.parse.urlsplit(self.path)
        kind = "text/plain" if asked.path == "/hello" else "application/octet-stream"
        path = os.path.join(ROOT, os.path.basename(asked.path))
        if asked.path in ("/radio/icy", "/radio/plain"):
            return self.on_air(asked.path == "/radio/icy" and self.headers.get("Icy-MetaData") == "1")
        known = trypt_hifi(asked.path, dict(urllib.parse.parse_qsl(asked.query)), "http://" + self.headers["Host"])
        if known:
            kind, body = known
        elif asked.path == "/hello":
            body = b"hello from the self-test"
        elif os.path.isfile(path):
            with open(path, "rb") as f:
                body = f.read()
        else:
            self.send_error(404)
            return
        size, first, last = len(body), 0, len(body) - 1
        asked = re.fullmatch(r"bytes=(\d+)-(\d*)", self.headers.get("Range", ""))
        if asked:
            first = int(asked[1])
            last = min(last, int(asked[2] or last))
            if first >= size:
                self.send_response(416)
                self.send_header("Content-Range", f"bytes */{size}")
                self.send_header("Content-Length", "0")
                self.end_headers()
                return
            self.send_response(206)
            self.send_header("Content-Range", f"bytes {first}-{last}/{size}")
        else:
            self.send_response(200)
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(last - first + 1))
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(body[first:last + 1])


server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
print(f"http://127.0.0.1:{server.server_address[1]}", flush=True)
server.serve_forever()
