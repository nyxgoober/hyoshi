import json
import socket
import threading

from hyoshi.ios import Host


def test_ffmpeg_round_trip_while_main_thread_waits():
    app, py = socket.socketpair()
    host = Host(py)
    threading.Thread(target=host._read, daemon=True).start()
    lines = app.makefile("r", encoding="utf-8")

    def reply():
        job = json.loads(lines.readline())["job"]
        app.sendall((json.dumps({"ffmpeg_result": job, "code": 1, "log": "boom"}) + "\n").encode())

    threading.Thread(target=reply, daemon=True).start()
    result = host.ffmpeg(["-i", "x"])
    assert (result.returncode, result.stderr) == (1, "boom")
