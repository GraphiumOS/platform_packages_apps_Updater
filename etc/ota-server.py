#!/usr/bin/env python3
"""Zero-config OTA server for the GrapheneOS Updater.

Usage:  python3 ota-server.py [directory-with-ota-zips] [http-port]
Put full and/or incremental OTA zips in the directory. The phone (on the same Wi-Fi) finds this
server by UDP broadcast and pulls the newest matching package automatically.
"""
import http.server, json, os, socketserver, sys, threading, zipfile, socket

DIR = os.path.abspath(sys.argv[1] if len(sys.argv) > 1 else ".")
HTTP_PORT = int(sys.argv[2]) if len(sys.argv) > 2 else 8000
DISCOVERY_PORT = 48500
_cache = {}

def meta(path):
    st = os.stat(path)
    key = (path, st.st_mtime, st.st_size)
    if key in _cache:
        return _cache[key]
    try:
        with zipfile.ZipFile(path) as z:
            lines = z.read("META-INF/com/android/metadata").decode().splitlines()
        m = dict(l.split("=", 1) for l in lines if "=" in l)
    except Exception:
        m = None
    _cache[key] = m
    return m

def pick(device, incremental):
    best = None
    for name in os.listdir(DIR):
        if not name.endswith(".zip"):
            continue
        full_path = os.path.join(DIR, name)
        m = meta(full_path)
        if not m:
            continue
        devs = m.get("pre-device", "").split(",")
        if device not in devs:
            continue
        pre = m.get("pre-build-incremental")
        if pre is not None and pre != incremental:
            continue  # incremental for a different source build
        ts = int(m.get("post-timestamp", 0))
        is_inc = pre is not None
        size = os.path.getsize(full_path)
        # newest wins; on a tie prefer the smaller incremental package
        rank = (ts, is_inc)
        if best is None or rank > best[0]:
            best = (rank, name, ts, m, size, is_inc)
    return best

def discovery():
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    s.bind(("", DISCOVERY_PORT))
    while True:
        data, addr = s.recvfrom(1024)
        parts = data.decode(errors="replace").split("\n")
        if len(parts) < 3 or parts[0] != "GOS_OTA_DISCOVER":
            continue
        b = pick(parts[1], parts[2])
        if b:
            _, name, ts, m, size, is_inc = b
            lines = [
                f"file={name}",
                f"port={HTTP_PORT}",
                f"timestamp={ts}",
                f"build={m.get('post-build-incremental', '')}",
                f"size={size}",
                f"incremental={'1' if is_inc else '0'}",
                f"security_patch={m.get('post-security-patch-level', '')}",
                f"post_build={m.get('post-build', '')}",
            ]
            if os.path.isfile(os.path.join(DIR, "whats_new.txt")):
                lines.append("whats_new=whats_new.txt")
            s.sendto(("\n".join(lines) + "\n").encode(), addr)
            print(f"offered {name} ({size} bytes) to {addr[0]} ({parts[1]} {parts[2]})", flush=True)

class H(http.server.SimpleHTTPRequestHandler):
    def __init__(self, *a, **k):
        super().__init__(*a, directory=DIR, **k)

if __name__ == "__main__":
    threading.Thread(target=discovery, daemon=True).start()
    print(f"serving {DIR} on :{HTTP_PORT}, discovery on UDP :{DISCOVERY_PORT}")
    socketserver.ThreadingTCPServer.allow_reuse_address = True
    socketserver.ThreadingTCPServer(("", HTTP_PORT), H).serve_forever()
