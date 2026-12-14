from __future__ import annotations

import contextlib
from collections.abc import AsyncIterator
from contextlib import AbstractAsyncContextManager, asynccontextmanager
from types import TracebackType
from typing import Self

from mpp.admin_types import ServerInfo
from mpp.aio.admin import AsyncAdmin
from mpp.aio.project import AsyncProject
from mpp.aio.shared_modules import AsyncSharedModules
from mpp.aio.transaction import AsyncTransaction
from mpp.document import Document
from mpp.errors import MppError
from mpp.internal.client_core import ClientCore
from mpp.internal.connection_factory import open_streams
from mpp.internal.descriptors import server
from mpp.internal.request_channel import jittered_backoff
from mpp.internal.response_decoder import document, strings
from mpp.settings import ClientSettings


class AsyncMppClient:
    def __init__(self, core: ClientCore) -> None:
        self._core = core
        self._context = core.context

    @classmethod
    async def connect(cls, settings: ClientSettings | None = None) -> AsyncMppClient:
        return cls(await ClientCore.open(settings or ClientSettings(), jittered_backoff, open_streams))

    @property
    def settings(self) -> ClientSettings:
        return self._core.settings

    def project(self, name: str) -> AsyncProject:
        return AsyncProject(self._context, name)

    async def list_projects(self) -> tuple[str, ...]:
        reply = await self._context.channel.send("LIST_PROJECTS", self._context.encoder.list_projects())
        return strings(reply.get("projects"))

    async def server_info(self) -> ServerInfo:
        reply = await self._context.channel.send("SERVER_INFO", self._context.encoder.server_info())
        return server(document(reply, "server") or {})

    async def project_stats(self) -> Document:
        reply = await self._context.channel.send("GET_PROJECT_STATS", self._context.encoder.project_stats())
        return document(reply, "stats") or {}

    async def change_password(self, current_password: str, new_password: str) -> None:
        username = self._context.username
        if username is None:
            raise MppError("the client has no credentials to change")
        await self._context.channel.send(
            "SET_PASSWORD", self._context.scripts.set_password(username, current_password, new_password)
        )

    def admin(self) -> AsyncAdmin:
        return AsyncAdmin(self._context)

    def shared_modules(self) -> AsyncSharedModules:
        return AsyncSharedModules(self._context)

    async def begin_transaction(self) -> AsyncTransaction:
        return AsyncTransaction(await self._core.begin_transaction())

    def transaction(self) -> AbstractAsyncContextManager[AsyncTransaction]:
        return self._transaction()

    @asynccontextmanager
    async def _transaction(self) -> AsyncIterator[AsyncTransaction]:
        transaction = await self.begin_transaction()
        try:
            yield transaction
        except BaseException:
            if transaction.is_open:
                with contextlib.suppress(Exception):
                    await transaction.rollback()
            raise
        if transaction.is_open:
            await transaction.commit()

    async def close(self) -> None:
        await self._core.close()

    async def __aenter__(self) -> Self:
        return self

    async def __aexit__(
        self,
        exc_type: type[BaseException] | None,
        exc: BaseException | None,
        traceback: TracebackType | None,
    ) -> None:
        await self.close()
