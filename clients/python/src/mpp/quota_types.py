from __future__ import annotations

from dataclasses import dataclass
from enum import StrEnum


class ProjectQuota(StrEnum):
    COLLECTIONS = "collections"
    PROCEDURES = "procedures"
    SCHEDULES = "schedules"
    ENTRYPOINTS = "entrypoints"
    MIDDLEWARES = "middlewares"
    STATIC_MOUNTS = "staticMounts"
    RESOURCES = "resources"
    CONCURRENT_SCRIPTS = "concurrentScripts"
    LIVE_STREAMS = "liveStreams"
    DATA_BYTES = "dataBytes"
    FILE_BYTES = "fileBytes"
    FILE_ENTRIES = "fileEntries"
    SERVICES = "services"
    SERVICE_MEMORY_BYTES = "serviceMemoryBytes"
    SERVICE_INSTRUCTIONS_PER_SECOND = "serviceInstructionsPerSecond"


@dataclass(frozen=True, slots=True)
class EffectiveQuota:
    limit: int
    unlimited: bool
    overridden: bool
