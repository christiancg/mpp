from __future__ import annotations

from collections.abc import Mapping, Sequence

from mpp.internal.pipeline_encoder import PipelineEncoder
from mpp.internal.values_codec import NO_ZONE, EncodeOptions, Json, JsonObject, encode_document, encode_value
from mpp.query.types import Filter, PipelineStep
from mpp.query.update import Update
from mpp.quota_types import ProjectQuota


def request(kind: str, project: str | None = None, collection: str | None = None) -> JsonObject:
    frame: JsonObject = {"type": kind}
    if project is not None:
        frame["projectName"] = project
    if collection is not None:
        frame["collectionName"] = collection
    return frame


def _dirty(frame: JsonObject, dirty_read: bool) -> JsonObject:
    return {**frame, "dirtyRead": True} if dirty_read else frame


def _quotas(quotas: Mapping[ProjectQuota, int | None]) -> JsonObject:
    encoded: JsonObject = {}
    for quota, value in quotas.items():
        encoded[str(quota)] = value
    return encoded


class RequestEncoder:
    __slots__ = ("_options", "pipeline")

    def __init__(self, options: EncodeOptions = NO_ZONE) -> None:
        self._options = options
        self.pipeline = PipelineEncoder(options)

    def document(self, value: object) -> JsonObject:
        return encode_document(value, self._options)

    def value(self, value: object, path: str) -> Json:
        return encode_value(value, path, self._options)

    @staticmethod
    def authenticate(username: str, password: str) -> JsonObject:
        return {**request("AUTHENTICATE"), "username": username, "password": password}

    @staticmethod
    def save(project: str, collection: str, document: JsonObject) -> JsonObject:
        return {**request("SAVE", project, collection), "object": document}

    @staticmethod
    def insert(project: str, collection: str, document: JsonObject) -> JsonObject:
        return {**request("SAVE", project, collection), "failOnUpdate": True, "object": document}

    @staticmethod
    def bulk_save(project: str, collection: str, documents: list[JsonObject]) -> JsonObject:
        objects: list[Json] = list(documents)
        return {**request("BULK_SAVE", project, collection), "objects": objects}

    @staticmethod
    def bulk_insert(project: str, collection: str, documents: list[JsonObject]) -> JsonObject:
        objects: list[Json] = list(documents)
        return {**request("BULK_SAVE", project, collection), "failOnUpdate": True, "objects": objects}

    @staticmethod
    def find_by_id(project: str, collection: str, document_id: str, dirty_read: bool) -> JsonObject:
        return _dirty({**request("FIND_BY_ID", project, collection), "_id": document_id}, dirty_read)

    @staticmethod
    def delete(project: str, collection: str, document_id: str) -> JsonObject:
        return {**request("DELETE", project, collection), "_id": document_id}

    def update_where(self, project: str, collection: str, condition: Filter, patch: JsonObject) -> JsonObject:
        return {**request("SAVE", project, collection), "condition": self.pipeline.filter(condition), "object": patch}

    def update(self, project: str, collection: str, condition: Filter, changes: Update) -> JsonObject:
        return {
            **request("SAVE", project, collection),
            "condition": self.pipeline.filter(condition),
            **self.pipeline.changes(changes),
        }

    def update_by_id(self, project: str, collection: str, document_id: str, changes: Update) -> JsonObject:
        return {**request("SAVE", project, collection), "_id": document_id, **self.pipeline.changes(changes)}

    def delete_where(self, project: str, collection: str, condition: Filter) -> JsonObject:
        return {**request("DELETE", project, collection), "condition": self.pipeline.filter(condition)}

    def aggregate(
        self,
        project: str,
        collection: str,
        steps: Sequence[PipelineStep],
        dirty_read: bool,
        analyze: bool,
    ) -> JsonObject:
        frame = {**request("AGGREGATE", project, collection), "aggregationSteps": self.pipeline.steps(steps)}
        return _dirty({**frame, "analyze": True} if analyze else frame, dirty_read)

    def listen(self, project: str, collection: str, steps: Sequence[PipelineStep]) -> JsonObject:
        return {**request("LISTEN", project, collection), "aggregationSteps": self.pipeline.steps(steps)}

    @staticmethod
    def stop_listen(listen_id: str) -> JsonObject:
        return {**request("STOP_LISTEN"), "listenId": listen_id}

    @staticmethod
    def list_projects() -> JsonObject:
        return request("LIST_PROJECTS")

    @staticmethod
    def create_project(project: str, quotas: Mapping[ProjectQuota, int] | None = None) -> JsonObject:
        frame = request("CREATE_PROJECT", project)
        return {**frame, "quotas": _quotas(quotas)} if quotas else frame

    @staticmethod
    def drop_project(project: str) -> JsonObject:
        return request("DROP_PROJECT", project)

    @staticmethod
    def list_collections(project: str) -> JsonObject:
        return request("LIST_COLLECTIONS", project)

    @staticmethod
    def create_collection(project: str, collection: str) -> JsonObject:
        return request("CREATE_COLLECTION", project, collection)

    @staticmethod
    def drop_collection(project: str, collection: str) -> JsonObject:
        return request("DROP_COLLECTION", project, collection)

    @staticmethod
    def create_index(project: str, collection: str, fields: Sequence[str]) -> JsonObject:
        frame = request("CREATE_INDEX", project, collection)
        if len(fields) == 1:
            return {**frame, "fieldName": fields[0]}
        names: list[Json] = list(fields)
        return {**frame, "fieldNames": names}

    @staticmethod
    def create_unique_index(project: str, collection: str, index_name: str) -> JsonObject:
        return {**request("CREATE_INDEX", project, collection), "fieldName": index_name, "unique": True}

    @staticmethod
    def create_text_index(project: str, collection: str, field: str) -> JsonObject:
        return {**request("CREATE_INDEX", project, collection), "fieldName": field, "text": True}

    @staticmethod
    def drop_index(project: str, collection: str, field: str) -> JsonObject:
        return {**request("DROP_INDEX", project, collection), "fieldName": field}

    @staticmethod
    def drop_text_index(project: str, collection: str, field: str) -> JsonObject:
        return {**request("DROP_INDEX", project, collection), "fieldName": field, "text": True}

    @staticmethod
    def reindex(project: str, collection: str, fields: Sequence[str]) -> JsonObject:
        frame = request("REINDEX", project, collection)
        names: list[Json] = list(fields)
        return {**frame, "fieldNames": names} if names else frame

    @staticmethod
    def reindex_primary_key(project: str, collection: str) -> JsonObject:
        return {**request("REINDEX", project, collection), "primaryKey": True}

    @staticmethod
    def save_schema(project: str, collection: str, schema: JsonObject) -> JsonObject:
        return {**request("SAVE_SCHEMA", project, collection), "schema": schema}

    @staticmethod
    def get_schema(project: str, collection: str) -> JsonObject:
        return request("GET_SCHEMA", project, collection)

    @staticmethod
    def delete_schema(project: str, collection: str) -> JsonObject:
        return request("DELETE_SCHEMA", project, collection)

    @staticmethod
    def start_transaction() -> JsonObject:
        return request("START_TRANSACTION")

    @staticmethod
    def commit_transaction() -> JsonObject:
        return request("COMMIT_TRANSACTION")

    @staticmethod
    def rollback_transaction() -> JsonObject:
        return request("ROLLBACK_TRANSACTION")

    @staticmethod
    def server_info() -> JsonObject:
        return request("SERVER_INFO")

    @staticmethod
    def project_stats(project: str | None = None) -> JsonObject:
        return request("GET_PROJECT_STATS", project)

    @staticmethod
    def close_connection() -> JsonObject:
        return request("CLOSE_CONNECTION")

    @staticmethod
    def set_project_owners(project: str, owners: Sequence[str]) -> JsonObject:
        names: list[Json] = list(owners)
        return {**request("SET_PROJECT_OWNERS", project), "owners": names}

    @staticmethod
    def set_project_quotas(project: str, quotas: Mapping[ProjectQuota, int | None]) -> JsonObject:
        if not quotas:
            raise ValueError("set_quotas names at least one quota")
        return {**request("SET_PROJECT_QUOTAS", project), "quotas": _quotas(quotas)}
