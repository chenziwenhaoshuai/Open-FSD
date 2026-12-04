"""Minimal TT-Car ESP32 WebSocket/HTTP mock for app integration tests."""

from __future__ import annotations

import argparse
import base64
import hashlib
import json
import socket
import socketserver
import threading
import time
from pathlib import Path


STATE = {
    "angle": 90,
    "targetAngle": 90,
    "throttle": 0,
    "targetThrottle": 0,
    "drivePct": 0,
    "lastCommand": "",
    "updated": 0.0,
}
LOCK = threading.Lock()


def parse_headers(data: bytes) -> tuple[str, dict[str, str]]:
    text = data.decode("latin1", errors="replace")
    lines = text.split("\r\n")
    request = lines[0] if lines else ""
    headers: dict[str, str] = {}
    for line in lines[1:]:
        if ":" in line:
            key, value = line.split(":", 1)
            headers[key.strip().lower()] = value.strip()
    return request, headers


def read_exact(sock: socket.socket, count: int) -> bytes:
    chunks = bytearray()
    while len(chunks) < count:
        chunk = sock.recv(count - len(chunks))
        if not chunk:
            raise ConnectionError("socket closed")
        chunks.extend(chunk)
    return bytes(chunks)


def apply_command(text: str) -> None:
    with LOCK:
        STATE["lastCommand"] = text
        STATE["updated"] = time.time()
        if text == "STOP":
            STATE["targetThrottle"] = 0
            return
        if text.startswith("A") and "," in text:
            try:
                angle_part, throttle_part = text.split(",", 1)
                angle = int(angle_part[1:])
                throttle = int(throttle_part[1:])
            except ValueError:
                return
            STATE["targetAngle"] = max(70, min(110, angle))
            STATE["targetThrottle"] = max(-100, min(100, throttle))
            STATE["angle"] = STATE["targetAngle"]
            STATE["throttle"] = STATE["targetThrottle"]
            STATE["drivePct"] = 0 if throttle == 0 else 60 + 40 * abs(throttle) // 100


class Handler(socketserver.BaseRequestHandler):
    def handle(self) -> None:
        self.request.settimeout(10)
        data = bytearray()
        while b"\r\n\r\n" not in data and len(data) < 8192:
            chunk = self.request.recv(4096)
            if not chunk:
                return
            data.extend(chunk)
        request, headers = parse_headers(bytes(data))
        if "upgrade" in headers and headers.get("upgrade", "").lower() == "websocket":
            self.websocket(headers)
            return
        with LOCK:
            body = json.dumps(STATE).encode()
        response = (
            "HTTP/1.1 200 OK\r\n"
            "Content-Type: application/json\r\n"
            f"Content-Length: {len(body)}\r\n"
            "Connection: close\r\n\r\n"
        ).encode() + body
        self.request.sendall(response)

    def websocket(self, headers: dict[str, str]) -> None:
        key = headers.get("sec-websocket-key", "")
        accept = base64.b64encode(
            hashlib.sha1(
                (key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").encode()
            ).digest()
        ).decode()
        response = (
            "HTTP/1.1 101 Switching Protocols\r\n"
            "Upgrade: websocket\r\n"
            "Connection: Upgrade\r\n"
            f"Sec-WebSocket-Accept: {accept}\r\n\r\n"
        )
        self.request.sendall(response.encode())
        while True:
            try:
                first = read_exact(self.request, 2)
            except (ConnectionError, TimeoutError, OSError):
                return
            opcode = first[0] & 0x0F
            masked = bool(first[1] & 0x80)
            length = first[1] & 0x7F
            if length == 126:
                length = int.from_bytes(read_exact(self.request, 2), "big")
            elif length == 127:
                length = int.from_bytes(read_exact(self.request, 8), "big")
            mask = read_exact(self.request, 4) if masked else b""
            payload = read_exact(self.request, length)
            if masked:
                payload = bytes(value ^ mask[index % 4] for index, value in enumerate(payload))
            if opcode == 8:
                return
            if opcode == 9:
                continue
            if opcode == 1:
                text = payload.decode("ascii", errors="replace")
                apply_command(text)


class Server(socketserver.ThreadingTCPServer):
    allow_reuse_address = True
    daemon_threads = True


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=8081)
    parser.add_argument("--log", default="")
    args = parser.parse_args()
    server = Server((args.host, args.port), Handler)
    path = Path(args.log) if args.log else None
    print(f"mock car listening on {args.host}:{args.port}", flush=True)

    def report() -> None:
        last = ""
        while True:
            time.sleep(0.2)
            with LOCK:
                snapshot = dict(STATE)
            line = json.dumps(snapshot, ensure_ascii=False)
            if line != last:
                last = line
                print(line, flush=True)
                if path:
                    path.parent.mkdir(parents=True, exist_ok=True)
                    path.write_text(line + "\n", encoding="utf-8")

    threading.Thread(target=report, daemon=True).start()
    server.serve_forever()


if __name__ == "__main__":
    main()
