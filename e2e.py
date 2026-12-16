"""Run the combined AntiPopup jar on loopback with Paper and Velocity."""
import argparse
import hashlib
import io
import json
import shutil
import socket
import struct
import subprocess
import time
import uuid
import zipfile
from contextlib import contextmanager
from pathlib import Path
from urllib.request import Request, urlopen

ROOT = Path(__file__).resolve().parent
RUN = ROOT / "run" / "e2e"
HOST = "127.0.0.1"
PAPER = {
    # Minecraft version, Paper build, protocol and server jar checksum.
    "1.19.2": (307, 760, "2eb5c7459ec94bcdc597ed711d549a3ab4b0fda13e412a0792a1a069b5903864"),
    "1.21.11": (133, 774, "2b1e11c038d4ea44d7932c3bbd00c41b120f7e5b7824dd008fdc4dd18e5e8db1"),
    "26.4": (71, 778, "78efd34434bddbce82c796b2a5829ecebe1a7ef96260ecb66d380e0da5c69ddd"),
}


def download(name, digest):
    path = RUN.parent / name
    if not path.exists():
        url = f"https://fill-data.papermc.io/v1/objects/{digest}/{name}"
        request = Request(url, headers={"User-Agent": "AntiPopup/1.0 (https://github.com/Telesphoreo/AntiPopup)"})
        with urlopen(request, timeout=60) as response:
            data = response.read()
        if hashlib.sha256(data).hexdigest() != digest:
            raise ValueError(f"Bad download for {name}")
        path.write_bytes(data)
    if hashlib.sha256(path.read_bytes()).hexdigest() != digest:
        raise ValueError(f"Bad checksum for {path}")
    return path


def free_port():
    with socket.socket() as sock:
        sock.bind((HOST, 0))
        return sock.getsockname()[1]


@contextmanager
def server(name, jar, plugin, ready, stop, java):
    folder = RUN / name
    plugins = folder / "plugins"
    plugins.mkdir(exist_ok=True)
    shutil.copyfile(plugin, plugins / "AntiPopup.jar")
    log = folder / "console.log"
    with log.open("w") as out:
        process = subprocess.Popen([java, "-Xmx2G", "-XX:ActiveProcessorCount=4", "-jar", jar, "nogui"],
                                   cwd=folder, stdin=subprocess.PIPE, stdout=out, stderr=subprocess.STDOUT)
        try:
            deadline = time.monotonic() + 180
            while process.poll() is None and time.monotonic() < deadline:
                if ready in log.read_text(errors="replace"):
                    print(f"{name} ready", flush=True)
                    yield
                    return
                time.sleep(0.5)
            raise RuntimeError(log.read_text(errors="replace")[-3000:])
        finally:
            if process.poll() is None:
                process.stdin.write((stop + "\n").encode())
                process.stdin.flush()
                try:
                    process.wait(timeout=30)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait()


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--accept-eula", action="store_true", required=True,
                        help="Confirm acceptance of https://aka.ms/MinecraftEULA")
    parser.add_argument("plugin", type=Path)
    parser.add_argument("--java", default="java")
    parser.add_argument("--mc", choices=PAPER, default="26.4")
    args = parser.parse_args()
    paper = RUN / f"paper-{args.mc}"
    proxy = RUN / "velocity"
    for folder in (paper, proxy):
        folder.mkdir(parents=True, exist_ok=True)
    backend = free_port()
    build, protocol, digest = PAPER[args.mc]
    paper_jar = download(f"paper-{args.mc}-{build}.jar", digest)
    (paper / "eula.txt").write_text("eula=true\n")
    (paper / "server.properties").write_text(
        f"server-ip={HOST}\nserver-port={backend}\nonline-mode=false\nenforce-secure-profile=false\n"
        "view-distance=2\nsimulation-distance=2\nnetwork-compression-threshold=-1\nwhite-list=true\n")
    players = []
    for name in ("Direct", "Proxied"):
        digest = hashlib.md5(f"OfflinePlayer:{name}".encode()).digest()
        players.append({"name": name, "uuid": str(uuid.UUID(bytes=digest, version=3))})
    (paper / "whitelist.json").write_text(json.dumps(players))
    config_file = paper / "plugins" / "AntiPopup" / "config.yml"
    config_file.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(args.plugin) as jar:
        config_file.write_bytes(jar.read("config.yml"))
    with server(paper.name, paper_jar, args.plugin, "Done (", "stop", args.java):
        if args.mc != "26.4":
            verify_status(backend, "Direct", protocol)
            print(f"Paper {args.mc} status passed")
            return
        velocity_jar = download("velocity-4.4.1-1.jar", "b42e65870c967e066c4ec464fcebfa115658facb676e0cce6077116b094e0b78")
        port = free_port()
        with zipfile.ZipFile(velocity_jar) as jar:
            config = jar.read("default-velocity.toml").decode()
        config = config.replace("0.0.0.0:25565", f"{HOST}:{port}").replace("127.0.0.1:30066", f"{HOST}:{backend}")
        for key in ("online-mode", "force-key-authentication"):
            config = config.replace(f"{key} = true", f"{key} = false")
        (proxy / "velocity.toml").write_text(config.replace("compression-threshold = 256", "compression-threshold = -1"))
        with server("velocity", velocity_jar, args.plugin, "Done (", "end", args.java):
            verify(backend, "Direct")
            verify(port, "Proxied")
            if "first-run: false" not in config_file.read_text():
                raise AssertionError("Paper did not complete the scheduled first-run checks")


def varint(n):
    return bytes([n]) if n < 128 else bytes([128 | (n & 127)]) + varint(n >> 7)


def read_int(stream):
    result = 0
    for shift in range(0, 35, 7):
        byte = stream.read(1)
        if not byte:
            raise EOFError("Connection closed")
        result |= (byte[0] & 127) << shift
        if byte[0] < 128:
            return result
    raise ValueError("Invalid VarInt")


def string(text):
    data = text.encode()
    return varint(len(data)) + data


def send(sock, packet, data=b""):
    body = varint(packet) + data
    sock.sendall(varint(len(body)) + body)


def receive(stream):
    packet = io.BytesIO(stream.read(read_int(stream)))
    return read_int(packet), packet.read()


def connect(port, state, protocol=778):
    sock = socket.create_connection((HOST, port), timeout=20)
    send(sock, 0, varint(protocol) + string(HOST) + struct.pack(">HB", port, state))
    return sock


def verify_status(port, name, protocol):
    with connect(port, 1, protocol) as sock, sock.makefile("rb") as stream:
        send(sock, 0)
        _, payload = receive(stream)
        data = io.BytesIO(payload)
        status = json.loads(data.read(read_int(data)))
        if status.get("preventsChatReports") is not True or status["version"]["protocol"] != protocol:
            raise AssertionError(f"{name} status: {status}")


def verify(port, name):
    verify_status(port, name, 778)
    with connect(port, 2) as sock, sock.makefile("rb") as stream:
        send(sock, 0, string(name) + uuid.uuid4().bytes)
        packet, body = receive(stream)
        if packet != 2:
            raise AssertionError(f"Login: {packet} {body!r}")
        send(sock, 3)
        while True:
            packet, body = receive(stream)
            if packet == 15:
                send(sock, 7, b"\0")
            elif packet == 4:
                send(sock, 4, body)
            elif packet == 2:
                raise AssertionError(body)
            elif packet == 3:
                send(sock, 3)
                break

        message = "AntiPopup" + uuid.uuid4().hex
        joined = sent = False
        deadline = time.monotonic() + 30
        while time.monotonic() < deadline:
            packet, body = receive(stream)
            if packet == 51:
                if body[-1] != 1:
                    raise AssertionError("Missing secure chat flag")
                joined = True
            elif packet == 74:
                position = io.BytesIO(body)
                teleport = read_int(position)
                xyz = position.read(24)
                position.read(24)  # Skip the three motion components.
                if not sent:
                    # Allow Paper to record the spawn position on its first player tick.
                    time.sleep(0.15)
                send(sock, 0, varint(teleport) + xyz + position.read(8))
                if joined and not sent:
                    send(sock, 44)
                    # Timestamp, salt, no signature, empty last-seen set and checksum.
                    send(sock, 9, string(message) + struct.pack(">qq", int(time.time() * 1000), 0) + bytes(6))
                    sent = True
            elif packet == 12:
                send(sock, 11, struct.pack(">f", 4))
            elif packet == 46:
                send(sock, 28, body)
            elif packet in (33, 67):
                raise AssertionError(f"Disconnect or player chat: {packet} {body!r}")
            elif packet == 125 and message.encode() in body:
                if name.encode() not in body or body[-1]:
                    raise AssertionError(f"Bad system chat: {body!r}")
                print(f"{name}: status, secure chat flag and system chat passed", flush=True)
                return
        raise TimeoutError(f"{name} joined={joined} sent={sent}")


if __name__ == "__main__":
    main()
