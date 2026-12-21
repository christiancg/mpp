import http.client
import json
import socket
import ssl
import time


class Reply:
    def __init__(self, status: int, headers, body: bytes):
        pairs = list(headers.items()) if isinstance(headers, dict) else list(headers)
        self.status = status
        self.headers = {key.lower(): value for key, value in pairs}
        self.header_values = {}
        for key, value in pairs:
            self.header_values.setdefault(key.lower(), []).append(value)
        self.body = body

    def json(self):
        return json.loads(self.body.decode("utf-8"))

    def text(self) -> str:
        return self.body.decode("utf-8")


def unverified_context() -> ssl.SSLContext:
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    context.check_hostname = False
    context.verify_mode = ssl.CERT_NONE
    return context


def read_until_closed(sock: socket.socket, timeout: float = 10.0) -> bytes:
    sock.settimeout(timeout)
    chunks = []
    try:
        while True:
            chunk = sock.recv(65536)
            if not chunk:
                break
            chunks.append(chunk)
    except (ConnectionResetError, socket.timeout):
        pass
    return b"".join(chunks)


class HttpTarget:
    def __init__(self, host: str, port: int):
        self.host = host
        self.port = port

    def https_connection(self) -> http.client.HTTPSConnection:
        return http.client.HTTPSConnection(self.host, self.port, timeout=15, context=unverified_context())

    def raw_socket(self) -> socket.socket:
        return socket.create_connection((self.host, self.port), timeout=10)

    def port_open(self) -> bool:
        try:
            with socket.create_connection((self.host, self.port), timeout=1):
                return True
        except OSError:
            return False

    def request(self, method: str, path: str, body=None, headers=None, tls: bool = False) -> Reply:
        connection = self.https_connection() if tls else http.client.HTTPConnection(self.host, self.port,
                                                                                     timeout=15)
        try:
            payload = json.dumps(body).encode("utf-8") if isinstance(body, (dict, list)) else body
            all_headers = dict(headers or {})
            if isinstance(body, (dict, list)):
                all_headers.setdefault("Content-Type", "application/json")
            connection.request(method, path, body=payload, headers=all_headers)
            response = connection.getresponse()
            return Reply(response.status, response.getheaders(), response.read())
        finally:
            connection.close()


class SseStream:
    def __init__(self, host: str, port: int, path: str, headers=None, timeout: float = 10.0):
        self.sock = socket.create_connection((host, port), timeout=timeout)
        lines = [f"GET {path} HTTP/1.1", f"Host: {host}", "Accept: text/event-stream"]
        lines += [f"{key}: {value}" for key, value in (headers or {}).items()]
        self.sock.sendall(("\r\n".join(lines) + "\r\n\r\n").encode("ascii"))
        self.buffer = b""
        self.closed = False
        self.comments = 0
        self.retry = None
        head = self._read_until(b"\r\n\r\n", timeout)
        if head is None:
            raise ConnectionError(f"no response head from {path}")
        status_line, *header_lines = head.decode("iso-8859-1").split("\r\n")
        self.status = int(status_line.split(" ")[1])
        self.headers = {}
        for line in header_lines:
            name, _, value = line.partition(":")
            self.headers[name.strip().lower()] = value.strip()
        self.body = b""
        if self.status != 200 or not self.headers.get("content-type", "").startswith("text/event-stream"):
            length = int(self.headers.get("content-length", "0"))
            while len(self.buffer) < length and self._fill(timeout):
                pass
            self.body = self.buffer[:length]

    def _fill(self, timeout: float) -> bool:
        if self.closed:
            return False
        self.sock.settimeout(max(timeout, 0.01))
        try:
            chunk = self.sock.recv(65536)
        except socket.timeout:
            return False
        except (ConnectionResetError, OSError):
            chunk = b""
        if not chunk:
            self.closed = True
            return False
        self.buffer += chunk
        return True

    def _read_until(self, marker: bytes, timeout: float):
        deadline = time.monotonic() + timeout
        while marker not in self.buffer:
            left = deadline - time.monotonic()
            if left <= 0 or not self._fill(left):
                if self.closed or time.monotonic() >= deadline:
                    return None
        block, _, self.buffer = self.buffer.partition(marker)
        return block

    def next_event(self, timeout: float = 10.0):
        deadline = time.monotonic() + timeout
        while True:
            block = self._read_until(b"\n\n", max(deadline - time.monotonic(), 0))
            if block is None:
                return None
            event = {"event": "message", "id": None, "data": None}
            fields = 0
            for line in block.decode("utf-8").split("\n"):
                if line.startswith(":"):
                    self.comments += 1
                    continue
                name, _, value = line.partition(": ")
                if name == "retry":
                    self.retry = int(value)
                    continue
                fields += 1
                event[name] = json.loads(value) if name == "data" else value
            if fields:
                return event

    def wait_closed(self, timeout: float = 10.0) -> bool:
        deadline = time.monotonic() + timeout
        while not self.closed and time.monotonic() < deadline:
            self._fill(deadline - time.monotonic())
        return self.closed

    def close(self):
        try:
            self.sock.close()
        except OSError:
            pass

    def __enter__(self):
        return self

    def __exit__(self, *_):
        self.close()
