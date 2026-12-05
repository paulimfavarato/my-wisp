#!/usr/bin/env python3
"""my-wisp server: receives dictation audio over HTTP and transcribes it with VoxType.

The phone records speech, POSTs it here, and gets the text back. Transcription
runs through the `voxtype transcribe` CLI, so it uses whatever engine and model
VoxType is configured with on this machine.

Standard library only. Configuration comes from environment variables:

  MYWISP_HOST      address to bind (default 127.0.0.1; expose it with `tailscale serve`)
  MYWISP_PORT      port to bind (default 8477)
  MYWISP_TOKEN     shared secret; requests need `Authorization: Bearer <token>`
  MYWISP_ALLOW_NO_TOKEN=1   run without a token (anyone who can reach the port can use it)
  MYWISP_VOXTYPE   voxtype binary (default: voxtype)
  MYWISP_ENGINE    optional engine override passed to `voxtype transcribe --engine`
  MYWISP_MAX_MB    largest accepted upload in MB (default 32)
"""

from __future__ import annotations

import hmac
import json
import logging
import os
import shutil
import subprocess
import sys
import tempfile
import threading
import time
import wave
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

HOST = os.environ.get("MYWISP_HOST", "127.0.0.1")
PORT = int(os.environ.get("MYWISP_PORT", "8477"))
TOKEN = os.environ.get("MYWISP_TOKEN", "")
ALLOW_NO_TOKEN = os.environ.get("MYWISP_ALLOW_NO_TOKEN", "") == "1"
VOXTYPE = os.environ.get("MYWISP_VOXTYPE", "voxtype")
ENGINE = os.environ.get("MYWISP_ENGINE", "")
MAX_BYTES = int(float(os.environ.get("MYWISP_MAX_MB", "32")) * 1024 * 1024)

TRANSCRIBE_TIMEOUT_SECS = 180
CONVERT_TIMEOUT_SECS = 60
TARGET_RATE = 16000
EXIT_CONFIG = 78  # sysexits EX_CONFIG; the systemd unit does not restart on it

log = logging.getLogger("mywisp")

# One transcription at a time: they all share the same GPU.
_transcribe_lock = threading.Lock()


class TranscriptionError(Exception):
    def __init__(self, status: HTTPStatus, message: str):
        super().__init__(message)
        self.status = status
        self.message = message


def wav_duration_if_ready(path: str) -> float | None:
    """Seconds of audio when the file is already 16 kHz mono 16-bit PCM, else None."""
    try:
        with wave.open(path, "rb") as wav:
            ready = (
                wav.getframerate() == TARGET_RATE
                and wav.getnchannels() == 1
                and wav.getsampwidth() == 2
                and wav.getcomptype() == "NONE"
            )
            return wav.getnframes() / TARGET_RATE if ready else None
    except (wave.Error, EOFError):
        return None


def looks_like_wav(path: str) -> bool:
    with open(path, "rb") as handle:
        header = handle.read(12)
    return header[:4] == b"RIFF" and header[8:12] == b"WAVE"


def convert_to_wav(src: str, dst: str) -> None:
    """Resample a WAV upload into the shape VoxType expects (16 kHz mono 16-bit).

    Uploads are untrusted, so ffmpeg never gets to guess what they are: left to auto-detect, it
    would treat a playlist as input and follow the files or URLs listed in it. Only WAV is
    accepted, the WAV demuxer is forced, and ffmpeg may open nothing but local files.
    """
    if not looks_like_wav(src):
        raise TranscriptionError(HTTPStatus.UNSUPPORTED_MEDIA_TYPE, "audio must be WAV")
    if shutil.which("ffmpeg") is None:
        raise TranscriptionError(
            HTTPStatus.UNSUPPORTED_MEDIA_TYPE,
            "audio must be 16 kHz mono 16-bit WAV (ffmpeg is not installed to convert it)",
        )
    command = [
        "ffmpeg", "-nostdin", "-hide_banner", "-loglevel", "error", "-y",
        "-protocol_whitelist", "file", "-f", "wav", "-i", src,
        "-vn", "-ar", str(TARGET_RATE), "-ac", "1", "-c:a", "pcm_s16le", "-f", "wav", dst,
    ]
    try:
        result = subprocess.run(command, capture_output=True, text=True, timeout=CONVERT_TIMEOUT_SECS)
    except subprocess.TimeoutExpired:
        raise TranscriptionError(HTTPStatus.GATEWAY_TIMEOUT, "audio conversion timed out")
    if result.returncode != 0:
        raise TranscriptionError(HTTPStatus.UNSUPPORTED_MEDIA_TYPE, "could not decode the audio")


def parse_voxtype_output(stdout: str) -> str:
    """Pull the transcript out of `voxtype transcribe` output.

    VoxType prints a few progress lines, a blank line, then the text:

        Loading audio file: "x.wav"
        Audio format: 16000 Hz, 1 channel(s), Int
        Processing 40000 samples (2.50s)...

        the transcript
    """
    lines = stdout.splitlines()
    for index, line in enumerate(lines):
        if line.startswith("Processing ") and "samples" in line:
            return "\n".join(lines[index + 1:]).strip()
    # Unknown layout (a newer VoxType?): the transcript is still the last block.
    blocks = [block.strip() for block in stdout.split("\n\n") if block.strip()]
    return blocks[-1] if blocks else ""


def run_voxtype(wav_path: str) -> str:
    command = [VOXTYPE, "transcribe"]
    if ENGINE:
        command += ["--engine", ENGINE]
    command.append(wav_path)
    try:
        result = subprocess.run(command, capture_output=True, text=True, timeout=TRANSCRIBE_TIMEOUT_SECS)
    except FileNotFoundError:
        raise TranscriptionError(HTTPStatus.INTERNAL_SERVER_ERROR, f"voxtype binary not found: {VOXTYPE}")
    except subprocess.TimeoutExpired:
        raise TranscriptionError(HTTPStatus.GATEWAY_TIMEOUT, "transcription timed out")
    if result.returncode != 0:
        tail = (result.stderr or result.stdout).strip().splitlines()[-1:] or ["unknown error"]
        log.error("voxtype failed (exit %s): %s", result.returncode, tail[0])
        raise TranscriptionError(HTTPStatus.BAD_GATEWAY, f"voxtype failed: {tail[0]}")
    return parse_voxtype_output(result.stdout)


def transcribe(audio: bytes) -> dict:
    started = time.monotonic()
    with tempfile.TemporaryDirectory(prefix="mywisp-") as workdir:
        upload = os.path.join(workdir, "upload")
        with open(upload, "wb") as handle:
            handle.write(audio)

        wav_path = upload
        audio_secs = wav_duration_if_ready(upload)
        if audio_secs is None:
            wav_path = os.path.join(workdir, "audio.wav")
            convert_to_wav(upload, wav_path)
            audio_secs = wav_duration_if_ready(wav_path) or 0.0

        if audio_secs < 0.1:
            text = ""
        else:
            with _transcribe_lock:
                text = run_voxtype(wav_path)

    elapsed_ms = int((time.monotonic() - started) * 1000)
    # The transcript itself is never logged: it is whatever the user dictated.
    log.info("transcribed %.1fs of audio in %d ms (%d chars)", audio_secs, elapsed_ms, len(text))
    return {"text": text, "audio_secs": round(audio_secs, 2), "elapsed_ms": elapsed_ms}


def voxtype_version() -> str:
    try:
        result = subprocess.run([VOXTYPE, "--version"], capture_output=True, text=True, timeout=10)
        return result.stdout.strip()
    except (OSError, subprocess.TimeoutExpired):
        return ""


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "mywisp/1"

    def log_message(self, fmt: str, *args) -> None:  # route access logs through logging
        log.debug("%s %s", self.address_string(), fmt % args)

    def _send_json(self, status: HTTPStatus, payload: dict) -> None:
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _fail(self, status: HTTPStatus, message: str) -> None:
        # The request body may be unread, so the connection cannot be reused.
        self.close_connection = True
        self._send_json(status, {"error": message})

    def _authorized(self) -> bool:
        if not TOKEN:
            return ALLOW_NO_TOKEN
        header = self.headers.get("Authorization", "")
        scheme, _, value = header.partition(" ")
        return scheme.lower() == "bearer" and hmac.compare_digest(value.strip(), TOKEN)

    def do_GET(self) -> None:
        if self.path.split("?", 1)[0] != "/health":
            self._fail(HTTPStatus.NOT_FOUND, "not found")
            return
        if not self._authorized():
            self._fail(HTTPStatus.UNAUTHORIZED, "missing or wrong token")
            return
        version = voxtype_version()
        self._send_json(HTTPStatus.OK, {"ok": bool(version), "voxtype": version, "engine": ENGINE or "voxtype default"})

    def do_POST(self) -> None:
        if self.path.split("?", 1)[0] != "/transcribe":
            self._fail(HTTPStatus.NOT_FOUND, "not found")
            return
        if not self._authorized():
            self._fail(HTTPStatus.UNAUTHORIZED, "missing or wrong token")
            return
        try:
            length = int(self.headers.get("Content-Length", ""))
        except ValueError:
            self._fail(HTTPStatus.LENGTH_REQUIRED, "Content-Length is required")
            return
        if length <= 0:
            self._fail(HTTPStatus.BAD_REQUEST, "empty body")
            return
        if length > MAX_BYTES:
            self._fail(HTTPStatus.REQUEST_ENTITY_TOO_LARGE, "audio too large")
            return

        audio = self.rfile.read(length)
        if len(audio) != length:
            self._fail(HTTPStatus.BAD_REQUEST, "upload was cut short")
            return
        try:
            self._send_json(HTTPStatus.OK, transcribe(audio))
        except TranscriptionError as error:
            self._send_json(error.status, {"error": error.message})
        except Exception:
            log.exception("unexpected failure while transcribing")
            self._send_json(HTTPStatus.INTERNAL_SERVER_ERROR, {"error": "internal error"})


def main() -> int:
    logging.basicConfig(
        level=os.environ.get("MYWISP_LOG", "INFO").upper(),
        format="%(asctime)s %(levelname)s %(message)s",
    )
    if shutil.which(VOXTYPE) is None:
        log.error("voxtype binary not found: %s", VOXTYPE)
        return 1
    if not TOKEN and not ALLOW_NO_TOKEN:
        log.error("MYWISP_TOKEN is not set; set it, or MYWISP_ALLOW_NO_TOKEN=1 to run without one")
        return EXIT_CONFIG
    server = ThreadingHTTPServer((HOST, PORT), Handler)
    server.daemon_threads = True
    log.info("listening on http://%s:%d (%s, token %s)", HOST, PORT, voxtype_version(), "on" if TOKEN else "off")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()
    return 0


if __name__ == "__main__":
    sys.exit(main())
