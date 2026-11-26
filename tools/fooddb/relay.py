#!/usr/bin/env python3
"""Relay stdin/stdout to a local TCP port (netcat substitute), for reaching serve.py via `podman exec -i`.

  python3 -I relay.py [PORT]      # default 8000
"""
import os, socket, sys, threading

s = socket.create_connection(('127.0.0.1', int(sys.argv[1]) if len(sys.argv) > 1 else 8000))


def up():
    while True:
        d = os.read(0, 65536)
        if not d:
            break
        s.sendall(d)
    s.shutdown(socket.SHUT_WR)


threading.Thread(target=up, daemon=True).start()
while True:
    d = s.recv(65536)
    if not d:
        break
    os.write(1, d)
