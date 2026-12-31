package org.ccg.mpp.data.admin;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonCustom;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;

public class AdminTriggerRunEntry extends DbEntry {
    private static final String TRIGGER_RUN_ID_FIELD = "triggerRunId";
    private static final String NODE_ID_FIELD = "nodeId";
    private static final String PROJECT_FIELD = "project";
    private static final String COLLECTION_FIELD = "collection";
    private static final String TRIGGER_NAME_FIELD = "triggerName";
    private static final String PROCEDURE_NAME_FIELD = "procedureName";
    private static final String EVENT_FIELD = "event";
    private static final String BATCH_MODE_FIELD = "batchMode";
    private static final String ACTING_USER_FIELD = "actingUser";
    private static final String TRIGGER_DEPTH_FIELD = "triggerDepth";
    private static final String FIRED_AT_FIELD = "firedAt";
    private static final String IDS_FIELD = "ids";
    private static final String DOCUMENTS_FIELD = "documents";
    private static final String STATUS_FIELD = "status";
    private static final String ATTEMPTS_FIELD = "attempts";
    private static final String LAST_ERROR_FIELD = "lastError";
    private static final String LAST_ERROR_AT_FIELD = "lastErrorAt";
    private static final String NEXT_ATTEMPT_AT_FIELD = "nextAttemptAt";
    private static final String PRIOR_VERSIONS_FIELD = "priorVersions";
    private static final String TRANSACTION_ID_FIELD = "transactionId";

    public static final long ABSENT_VERSION = -1L;

    private String triggerRunId;
    private String nodeId;
    private String targetProject;
    private String collName;
    private String triggerName;
    private String procedureName;
    private EventType eventType;
    private boolean batchMode;
    private String actingUser;
    private int triggerDepth;
    private long firedAt;
    private List<String> ids;
    private List<JsonObject> documents;
    private TriggerRunStatus status = TriggerRunStatus.PENDING;
    private int attempts;
    private String lastError;
    private long lastErrorAt;
    private long nextAttemptAt;
    private Map<String, Long> priorVersions = new LinkedHashMap<>();
    private String transactionId;

    private AdminTriggerRunEntry() {
        setProjectName(Globals.ADMIN_PROJECT_NAME);
        setCollectionName(Globals.ADMIN_TRIGGER_RUNS_COLLECTION_NAME);
        setData(new JsonObject());
        this.ids = new ArrayList<>();
        this.documents = new ArrayList<>();
    }

    public AdminTriggerRunEntry(String triggerRunId, long chunkSeq, String nodeId, String projectName, String collName,
            String triggerName, String procedureName, EventType eventType, boolean batchMode, String actingUser,
            int triggerDepth, long firedAt, List<String> ids, List<JsonObject> documents) {
        setProjectName(Globals.ADMIN_PROJECT_NAME);
        setCollectionName(Globals.ADMIN_TRIGGER_RUNS_COLLECTION_NAME);
        this.triggerRunId = triggerRunId;
        this.nodeId = nodeId;
        this.targetProject = projectName;
        this.collName = collName;
        this.triggerName = triggerName;
        this.procedureName = procedureName;
        this.eventType = eventType;
        this.batchMode = batchMode;
        this.actingUser = actingUser;
        this.triggerDepth = triggerDepth;
        this.firedAt = firedAt;
        this.ids = ids == null ? new ArrayList<>() : new ArrayList<>(ids);
        this.documents = documents == null ? new ArrayList<>() : new ArrayList<>(documents);
        set_id(buildId(triggerRunId, chunkSeq));
        setData(new JsonObject());
        syncData();
    }

    public static String buildId(String triggerRunId, long chunkSeq) {
        return triggerRunId + Globals.COLL_IDENTIFIER_SEPARATOR + chunkSeq;
    }

    public static String runIdOf(String recordId) {
        final var sep = recordId.lastIndexOf(Globals.COLL_IDENTIFIER_SEPARATOR);
        return sep > 0 ? recordId.substring(0, sep) : recordId;
    }

    public static AdminTriggerRunEntry fromJsonObject(JsonObject object) {
        final var result = new AdminTriggerRunEntry();
        result.setData(object);
        result.set_id(object.get(Globals.PK_FIELD).asJsonString().getValue());
        result.triggerRunId = readString(object, TRIGGER_RUN_ID_FIELD);
        result.nodeId = readString(object, NODE_ID_FIELD);
        result.targetProject = readString(object, PROJECT_FIELD);
        result.collName = readString(object, COLLECTION_FIELD);
        result.triggerName = readString(object, TRIGGER_NAME_FIELD);
        result.procedureName = readString(object, PROCEDURE_NAME_FIELD);
        result.eventType = EventType.valueOf(readString(object, EVENT_FIELD));
        result.batchMode = Boolean.parseBoolean(readString(object, BATCH_MODE_FIELD));
        result.actingUser = readString(object, ACTING_USER_FIELD);
        result.triggerDepth = intOrZero(readString(object, TRIGGER_DEPTH_FIELD));
        result.firedAt = longOrZero(readString(object, FIRED_AT_FIELD));
        result.ids = new ArrayList<>();
        if (object.has(IDS_FIELD)) {
            for (final var element : object.get(IDS_FIELD).asJsonArray().asList()) {
                result.ids.add(element.asJsonString().getValue());
            }
        }
        result.documents = new ArrayList<>();
        if (object.has(DOCUMENTS_FIELD)) {
            for (final var element : object.get(DOCUMENTS_FIELD).asJsonArray().asList()) {
                result.documents.add(element.asJsonObject());
            }
        }
        result.status = statusOf(readString(object, STATUS_FIELD));
        result.attempts = intOrZero(readString(object, ATTEMPTS_FIELD));
        result.lastError = readString(object, LAST_ERROR_FIELD);
        result.lastErrorAt = longOrZero(readString(object, LAST_ERROR_AT_FIELD));
        result.nextAttemptAt = longOrZero(readString(object, NEXT_ATTEMPT_AT_FIELD));
        result.priorVersions = readPriorVersions(object);
        result.transactionId = readString(object, TRANSACTION_ID_FIELD);
        return result;
    }

    private static Map<String, Long> readPriorVersions(JsonObject object) {
        final var versions = new LinkedHashMap<String, Long>();
        if (object.has(PRIOR_VERSIONS_FIELD) && object.get(PRIOR_VERSIONS_FIELD).isJsonArray()) {
            for (final var element : object.get(PRIOR_VERSIONS_FIELD).asJsonArray()) {
                if (element instanceof JsonArray pair && pair.size() == 2 && pair.get(0) instanceof JsonString id
                        && pair.get(1) instanceof JsonString version) {
                    versions.put(id.getValue(), Long.parseLong(version.getValue()));
                }
            }
        }
        return versions;
    }

    private static TriggerRunStatus statusOf(String value) {
        if (value == null) {
            return TriggerRunStatus.PENDING;
        }
        try {
            return TriggerRunStatus.valueOf(value);
        } catch (IllegalArgumentException unknown) {
            return TriggerRunStatus.PENDING;
        }
    }

    private static String readString(JsonObject object, String field) {
        if (!object.has(field) || !(object.get(field) instanceof JsonString value)) {
            return null;
        }
        return value.getValue();
    }

    private static int intOrZero(String value) {
        return value == null ? 0 : Integer.parseInt(value);
    }

    private static long longOrZero(String value) {
        return value == null ? 0L : Long.parseLong(value);
    }

    private void syncData() {
        final var data = getData();
        if (data == null) {
            return;
        }
        data.addProperty(TRIGGER_RUN_ID_FIELD, triggerRunId);
        data.addProperty(NODE_ID_FIELD, nodeId);
        data.addProperty(PROJECT_FIELD, targetProject);
        data.addProperty(COLLECTION_FIELD, collName);
        data.addProperty(TRIGGER_NAME_FIELD, triggerName);
        data.addProperty(PROCEDURE_NAME_FIELD, procedureName);
        data.addProperty(EVENT_FIELD, eventType.name());
        data.addProperty(BATCH_MODE_FIELD, Boolean.toString(batchMode));
        data.addProperty(ACTING_USER_FIELD, actingUser);
        data.addProperty(TRIGGER_DEPTH_FIELD, Integer.toString(triggerDepth));
        data.addProperty(FIRED_AT_FIELD, Long.toString(firedAt));
        final var idArray = new JsonArray();
        for (final var id : ids) {
            idArray.add(new JsonString(id));
        }
        data.add(IDS_FIELD, idArray);
        final var documentArray = new JsonArray();
        for (final var document : documents) {
            documentArray.add(document);
        }
        data.add(DOCUMENTS_FIELD, documentArray);
        data.addProperty(STATUS_FIELD, status.name());
        data.addProperty(ATTEMPTS_FIELD, Integer.toString(attempts));
        data.addProperty(LAST_ERROR_FIELD, lastError);
        data.addProperty(LAST_ERROR_AT_FIELD, Long.toString(lastErrorAt));
        data.addProperty(NEXT_ATTEMPT_AT_FIELD, Long.toString(nextAttemptAt));
        writePriorVersions(data);
        writeTransactionId(data);
        setData(data);
    }

    private void writePriorVersions(JsonObject data) {
        if (priorVersions.isEmpty()) {
            data.remove(PRIOR_VERSIONS_FIELD);
            return;
        }
        final var versions = new JsonArray();
        priorVersions.forEach((id, version) -> {
            final var pair = new JsonArray();
            pair.add(id);
            pair.add(Long.toString(version));
            versions.add(pair);
        });
        data.add(PRIOR_VERSIONS_FIELD, versions);
    }

    private void writeTransactionId(JsonObject data) {
        if (transactionId == null) {
            data.remove(TRANSACTION_ID_FIELD);
            return;
        }
        data.addProperty(TRANSACTION_ID_FIELD, transactionId);
    }

    public void stage(Map<String, Long> versionsBeforeTheWrite) {
        this.status = TriggerRunStatus.STAGED;
        this.priorVersions = new LinkedHashMap<>(versionsBeforeTheWrite);
        syncData();
    }

    public void narrowTo(Set<String> landedIds) {
        ids.removeIf(id -> !landedIds.contains(id));
        documents.removeIf(document -> !landedIds.contains(documentId(document)));
        confirm();
    }

    public boolean isEmpty() {
        return ids.isEmpty() && documents.isEmpty();
    }

    private void confirm() {
        this.status = TriggerRunStatus.PENDING;
        this.priorVersions = new LinkedHashMap<>();
        syncData();
    }

    private static String documentId(JsonObject document) {
        return document.has(Globals.PK_FIELD) && document.get(Globals.PK_FIELD).isJsonString()
                ? document.get(Globals.PK_FIELD).asJsonString().getValue()
                : null;
    }

    public void markAttempt(TriggerRunStatus newStatus, int attemptCount, String error, long nextAttempt) {
        this.status = newStatus;
        if (newStatus != TriggerRunStatus.STAGED) {
            this.priorVersions = new LinkedHashMap<>();
        }
        this.attempts = attemptCount;
        this.lastError = JsonCustom.asPlainText(error);
        this.lastErrorAt = error == null ? lastErrorAt : System.currentTimeMillis();
        this.nextAttemptAt = nextAttempt;
        syncData();
    }

    public TriggerRunStatus getStatus() {
        return status;
    }

    public Map<String, Long> getPriorVersions() {
        return priorVersions;
    }

    public String getTransactionId() {
        return transactionId;
    }

    public void setTransactionId(String transactionId) {
        this.transactionId = transactionId;
        syncData();
    }

    public int getAttempts() {
        return attempts;
    }

    public String getLastError() {
        return lastError;
    }

    public long getLastErrorAt() {
        return lastErrorAt;
    }

    public long getNextAttemptAt() {
        return nextAttemptAt;
    }

    public String getTriggerRunId() {
        return triggerRunId;
    }

    public String getNodeId() {
        return nodeId;
    }

    public String getTargetProject() {
        return targetProject;
    }

    public String getCollName() {
        return collName;
    }

    public String getTriggerName() {
        return triggerName;
    }

    public String getProcedureName() {
        return procedureName;
    }

    public EventType getEventType() {
        return eventType;
    }

    public boolean isBatchMode() {
        return batchMode;
    }

    public String getActingUser() {
        return actingUser;
    }

    public int getTriggerDepth() {
        return triggerDepth;
    }

    public long getFiredAt() {
        return firedAt;
    }

    public List<String> getIds() {
        return ids;
    }

    public List<JsonObject> getDocuments() {
        return documents;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o)
            return true;
        if (!(o instanceof AdminTriggerRunEntry that))
            return false;
        if (!super.equals(o))
            return false;
        return batchMode == that.batchMode && triggerDepth == that.triggerDepth && firedAt == that.firedAt
                && Objects.equals(triggerRunId, that.triggerRunId) && Objects.equals(nodeId, that.nodeId)
                && Objects.equals(targetProject, that.targetProject) && Objects.equals(collName, that.collName)
                && Objects.equals(triggerName, that.triggerName) && Objects.equals(procedureName, that.procedureName)
                && eventType == that.eventType && Objects.equals(actingUser, that.actingUser)
                && Objects.equals(ids, that.ids) && Objects.equals(documents, that.documents);
    }

    @Override
    public int hashCode() {
        return Objects.hash(super.hashCode(), triggerRunId, nodeId, targetProject, collName, triggerName, procedureName,
                eventType, batchMode, actingUser, triggerDepth, firedAt, ids, documents);
    }

    @Override
    public String toString() {
        return "AdminTriggerRunEntry(super=" + super.toString() + ", triggerRunId=" + triggerRunId + ", nodeId="
                + nodeId + ", targetProject=" + targetProject + ", collName=" + collName + ", triggerName="
                + triggerName + ", eventType=" + eventType + ", batchMode=" + batchMode + ", ids=" + ids.size()
                + ", documents=" + documents.size() + ")";
    }
}
