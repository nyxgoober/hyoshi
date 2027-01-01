"""iOS transport: the same JSON lines as desktop, over a loopback socket to Dart.

iOS cannot spawn processes, so FFmpeg runs in Dart (FFmpegKit). While a request runs, Python
sends ``{"ffmpeg": [args], "job": n}`` and waits for
``{"ffmpeg_result": n, "code": c, "log": "..."}``. A reader thread receives those replies
while the main thread is blocked inside the request.
"""

from __future__ import annotations

import itertools
import json
import os
import queue
import socket
import subprocess
import threading

from .bridge import Bridge
from .service import Service


class Host:
    def __init__(self, sock: socket.socket) -> None:
        self._in = sock.makefile("r", encoding="utf-8", newline="\n")
        self._out = sock.makefile("w", encoding="utf-8", newline="\n")
        self._requests: queue.Queue[str | None] = queue.Queue()
        self._results: queue.Queue[dict | None] = queue.Queue()
        self._jobs = itertools.count(1)

    def send(self, text: str) -> None:
        self._out.write(text + "\n")
        self._out.flush()

    def _read(self) -> None:
        try:
            for line in self._in:
                try:
                    message = json.loads(line)
                except ValueError:
                    message = None
                if isinstance(message, dict) and "ffmpeg_result" in message:
                    self._results.put(message)
                else:
                    self._requests.put(line)
        finally:
            self._results.put(None)
            self._requests.put(None)

    def ffmpeg(self, args: list[str]) -> subprocess.CompletedProcess:
        job = next(self._jobs)
        args = ["-hide_banner", *args]
        self.send(json.dumps({"ffmpeg": args, "job": job}))
        reply = self._results.get()
        if reply is None:
            raise RuntimeError("the app disconnected while FFmpeg was running")
        if reply["ffmpeg_result"] != job:
            raise RuntimeError("FFmpeg reply does not match the request")
        return subprocess.CompletedProcess(args, reply["code"], "", reply.get("log", ""))

    def install_ffmpeg(self) -> None:
        """Route both FFmpeg call sites to Dart; upstream files stay unmodified."""
        import encode
        import gs6_api

        def checked(cmd: list[str]) -> None:
            self.ffmpeg(["-loglevel", "error", "-y", *cmd]).check_returncode()

        encode._ffmpeg = checked
        gs6_api._ff = self.ffmpeg

    def serve(self) -> None:
        self.install_ffmpeg()
        bridge = Bridge(IosService(), on_event=lambda e: self.send(json.dumps(e)))
        threading.Thread(target=self._read, daemon=True).start()
        while (line := self._requests.get()) is not None:
            self.send(bridge.handle(line))


class IosService(Service):
    def init(self, ffmpeg: str = "", bases: str = "", data_dir: str = "") -> dict:
        # Service.init insists on an ffmpeg file. No binary exists on iOS and the calls
        # are replaced above, so any existing file satisfies the check.
        return super().init(ffmpeg or os.path.abspath(__file__), bases, data_dir)


def use_bundled_certificates() -> None:
    """Python's OpenSSL cannot read the iOS trust store, so HTTPS needs certifi's CA bundle."""
    import certifi

    os.environ["SSL_CERT_FILE"] = certifi.where()


def main() -> None:
    use_bundled_certificates()
    port = int(os.environ["HYOSHI_PORT"])
    with socket.create_connection(("127.0.0.1", port), timeout=10) as sock:
        sock.settimeout(None)
        host = Host(sock)
        host.send(json.dumps({"hello": os.environ["HYOSHI_TOKEN"]}))
        host.serve()
