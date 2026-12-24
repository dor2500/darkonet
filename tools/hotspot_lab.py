"""A misbehaving hotspot for testing Darkonet in an Android emulator.

Everything listens on 127.0.0.1 only, so no real device can reach it. The emulator sees it
through its fixed alias for the host, 10.0.2.2:

    python tools/hotspot_lab.py
    emulator -avd <name> -dns-server 127.0.0.1
    curl http://127.0.0.1:18053/portal      (clean, portal, forge, inject, strip, ghost, dead)

clean   forwards DNS untouched
portal  a login page until its button is pressed
forge   every name leads here, with a self-signed certificate
inject  adds a script to plain HTTP pages
strip   keeps github.com and wikipedia.org on plain HTTP
ghost   invents an address for names that do not exist
dead    no answers at all
"""
import socket
import ssl
import struct
import subprocess
import sys
import tempfile
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

HERE = "127.0.0.1"
ALIAS = "10.0.2.2"
UPSTREAM = ("1.1.1.1", 53)
MODES = ("clean", "portal", "forge", "inject", "strip", "ghost", "dead")
mode = "clean"


def lies_about(name):
    if mode in ("portal", "forge"):
        return True
    if mode == "inject":
        return name in ("detectportal.firefox.com", "captive.apple.com")
    if mode == "strip":
        return name in ("github.com", "wikipedia.org")
    return mode == "ghost" and name.startswith("zz")


def question(packet):
    labels, i = [], 12
    while packet[i]:
        labels.append(packet[i + 1:i + 1 + packet[i]].decode("ascii", "replace"))
        i += packet[i] + 1
    return ".".join(labels).lower(), struct.unpack(">H", packet[i + 1:i + 3])[0], packet[12:i + 5]


def serve_dns():
    server = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    server.bind((HERE, 53))

    def reply(packet, client):
        name, kind, raw = question(packet)
        if mode == "dead":
            return
        if lies_about(name):
            answer = b"\xc0\x0c" + struct.pack(">HHIH", 1, 1, 1, 4) + socket.inet_aton(ALIAS) if kind == 1 else b""
            data = packet[:2] + b"\x81\x80" + struct.pack(">HHHH", 1, bool(answer), 0, 0) + raw + answer
        else:
            with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as up:
                up.settimeout(4)
                up.sendto(packet, UPSTREAM)
                data = up.recv(4096)
        server.sendto(data, client)

    while True:
        try:
            packet, client = server.recvfrom(4096)
        except ConnectionResetError:  # Windows reports a client that left this way
            continue
        threading.Thread(target=reply, args=(packet, client), daemon=True).start()


LOGIN = """<!doctype html><html lang="he" dir="rtl"><meta charset="utf-8">
<meta name="viewport" content="width=device-width"><title>Lab Cafe</title>
<body style="font:18px sans-serif;margin:40px 24px;color:#222">
<h1>קפה מעבדה</h1><p>ברוכים הבאים לרשת האורחים. זה עמוד בדיקה.</p>
<form method="post" action="/login"><button style="font:inherit;padding:14px 28px">להתחבר</button></form>"""


class Web(BaseHTTPRequestHandler):
    def send(self, code, body="", **headers):
        data = body.encode()
        self.send_response(code)
        for k, v in headers.items():
            self.send_header(k, v)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        host = self.headers.get("Host", "")
        if mode == "portal":
            if host == ALIAS:
                self.send(200, LOGIN)
            else:
                self.send(302, Location=f"http://{ALIAS}/")
        elif self.path == "/generate_204":
            self.send(204)
        elif self.path == "/success.txt":
            self.send(200, "success\n" + ("<script>ad()</script>" if mode == "inject" else ""))
        else:
            self.send(200, "<html>plain page</html>")

    def do_POST(self):
        global mode
        mode = "clean"
        self.send(200, "<meta charset=utf-8><h1 dir=rtl>מחובר</h1>")

    def log_message(self, *args):
        pass


class Control(BaseHTTPRequestHandler):
    def do_GET(self):
        global mode
        if self.path[1:] in MODES:
            mode = self.path[1:]
        self.send_response(200)
        self.end_headers()
        self.wfile.write(mode.encode())

    def log_message(self, *args):
        pass


def main():
    keys = Path(tempfile.mkdtemp())
    subprocess.run(
        ["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "30", "-subj", "//CN=lab" if sys.platform == "win32" else "/CN=lab",
         "-keyout", str(keys / "k.pem"), "-out", str(keys / "c.pem")],
        check=True, capture_output=True,
    )
    tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    tls.load_cert_chain(keys / "c.pem", keys / "k.pem")
    secure = ThreadingHTTPServer((HERE, 443), Web)
    # Handshake in the worker thread, otherwise one stuck client blocks the rest.
    secure.socket = tls.wrap_socket(secure.socket, server_side=True, do_handshake_on_connect=False)
    for server in (secure, ThreadingHTTPServer((HERE, 80), Web), ThreadingHTTPServer((HERE, 18053), Control)):
        threading.Thread(target=server.serve_forever, daemon=True).start()
    print("lab is up")
    serve_dns()


if __name__ == "__main__":
    main()
