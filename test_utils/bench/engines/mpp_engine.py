import json
import socket
from typing import Optional

from engines.base import COLLECTION, INDEXED_FIELDS, Engine
from engines.base import DATABASE as PROJECT

USERNAME = "admin"
PASSWORD = "Bench-Admin-7kP4wZ"
PORT = 8989


class MppError(RuntimeError):
    pass


def _filter(field: str, operator: str, value) -> dict:
    return {"fieldOperatorType": operator, "field": field, "value": value}


class MppEngine(Engine):
    name = "mpp"

    def __init__(self, host: str = "mpp"):
        super().__init__(host)
        self.sock: Optional[socket.socket] = None
        self.reader = None

    def connect(self) -> None:
        self.close()
        sock = socket.create_connection((self.host, PORT), timeout=600)
        sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        self.sock = sock
        self.reader = sock.makefile("rb")
        self._ok(self._send({"type": "AUTHENTICATE", "username": USERNAME, "password": PASSWORD}))

    def close(self) -> None:
        for closeable in (self.reader, self.sock):
            if closeable is not None:
                closeable.close()
        self.sock = None
        self.reader = None

    def _send(self, payload: dict) -> dict:
        if self.sock is None or self.reader is None:
            raise MppError("not connected")
        self.sock.sendall(json.dumps(payload, separators=(",", ":")).encode() + b"\n")
        line = self.reader.readline()
        if not line:
            raise MppError("connection closed by the server")
        return json.loads(line)

    @staticmethod
    def _ok(response: dict, *accepted: str) -> dict:
        if response.get("status") not in ("OK",) + accepted:
            raise MppError(f"{response.get('status')} {response.get('errorCode')} {response.get('message')}")
        return response

    def _request(self, kind: str, **fields) -> dict:
        return self._send({"type": kind, "project": PROJECT, "collection": COLLECTION, **fields})

    def _aggregate(self, *steps: dict) -> list:
        response = self._ok(self._request("AGGREGATE", pipeline=list(steps)), "NOT_FOUND")
        return response.get("results") or []

    def _count(self, *steps: dict) -> int:
        rows = self._aggregate(*steps, {"type": "COUNT"})
        return int(rows[0]["count"]) if rows else 0

    def setup(self) -> None:
        self._ok(self._send({"type": "CREATE_PROJECT", "project": PROJECT}))
        self._ok(self._request("CREATE_COLLECTION"))
        for field in INDEXED_FIELDS:
            self._ok(self._request("CREATE_INDEX", field=field))

    def save_entrypoint(self, name: str, method: str, path: str, source: str) -> None:
        self._ok(self._send({"type": "SAVE_ENTRYPOINT", "project": PROJECT, "name": name, "method": method,
                             "path": path, "procedure": {"name": name, "source": source}}))

    def bulk_insert(self, docs: list) -> None:
        self._ok(self._request("BULK_SAVE", documents=docs))

    def insert(self, doc: dict) -> None:
        self._ok(self._request("SAVE", document=doc))

    def get(self, key: str) -> Optional[dict]:
        response = self._request("FIND_BY_ID", _id=key)
        return response.get("document") if response.get("status") == "OK" else None

    def update(self, doc: dict) -> bool:
        self._ok(self._request("SAVE", document=doc))
        return True

    def delete(self, key: str) -> bool:
        return self._request("DELETE", _id=key).get("status") == "OK"

    def find_eq(self, category: str, limit: int) -> list:
        return self._aggregate({"type": "FILTER", "operator": _filter("category", "EQUALS", category)},
                               {"type": "LIMIT", "limit": limit})

    def find_range(self, low: float, high: float, limit: int) -> list:
        between = {"conjunctionType": "AND", "operators": [_filter("price", "GREATER_THAN_EQUALS", low),
                                                           _filter("price", "SMALLER_THAN", high)]}
        return self._aggregate({"type": "FILTER", "operator": between},
                               {"type": "SORT", "field": "price", "ascending": True},
                               {"type": "LIMIT", "limit": limit})

    def count_range(self, low: float) -> int:
        return self._count({"type": "FILTER", "operator": _filter("price", "GREATER_THAN_EQUALS", low)})

    def scan_count(self, qty: int) -> int:
        return self._count({"type": "FILTER", "operator": _filter("qty", "EQUALS", qty)})

    def count_all(self) -> int:
        return self._count()
