package org.ccg.mpp.ops.req;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.ccg.mpp.data.auth.GlobalPermissionType;
import org.ccg.mpp.data.auth.PermissionLevel;
import org.ccg.mpp.data.auth.ScriptPermissionLevel;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ops.OperationType;

public abstract class PermissionsRequest extends OperationRequest {
    private String username;
    private Boolean admin;
    private JsonArray globalPermissions;
    private JsonObject projectPermissions;
    private JsonObject collectionPermissions;
    private JsonObject scriptPermissions;

    protected PermissionsRequest(OperationType type) {
        super(type, null, null);
        this.admin = false;
        this.globalPermissions = new JsonArray();
        this.projectPermissions = new JsonObject();
        this.collectionPermissions = new JsonObject();
        this.scriptPermissions = new JsonObject();
    }

    public Boolean getAdmin() {
        return admin != null && admin;
    }

    public Map<String, PermissionLevel> getCollectionPermissions() {
        if (collectionPermissions == null)
            return new HashMap<>();
        final var result = new HashMap<String, PermissionLevel>();
        for (var entry : collectionPermissions.entrySet()) {
            result.put(entry.getKey(), PermissionLevel.valueOf(entry.getValue().asJsonString().getValue()));
        }
        return result;
    }

    public Map<String, PermissionLevel> getProjectPermissions() {
        if (projectPermissions == null)
            return new HashMap<>();
        final var result = new HashMap<String, PermissionLevel>();
        for (var entry : projectPermissions.entrySet()) {
            result.put(entry.getKey(), PermissionLevel.valueOf(entry.getValue().asJsonString().getValue()));
        }
        return result;
    }

    public Set<GlobalPermissionType> getGlobalPermissions() {
        if (globalPermissions == null)
            return new HashSet<>();
        return globalPermissions.asList().stream().map(e -> GlobalPermissionType.valueOf(e.asJsonString().getValue()))
                .collect(Collectors.toSet());
    }

    public JsonObject getRawCollectionPermissions() {
        return collectionPermissions;
    }

    public JsonObject getRawProjectPermissions() {
        return projectPermissions;
    }

    public JsonObject getRawScriptPermissions() {
        return scriptPermissions;
    }

    public Map<String, ScriptPermissionLevel> getScriptPermissions() {
        if (scriptPermissions == null)
            return new HashMap<>();
        final var result = new HashMap<String, ScriptPermissionLevel>();
        for (var entry : scriptPermissions.entrySet()) {
            result.put(entry.getKey(), ScriptPermissionLevel.fromJson(entry.getValue()));
        }
        return result;
    }

    public String getUsername() {
        return username;
    }

    public void setAdmin(Boolean admin) {
        this.admin = admin;
    }

    public void setCollectionPermissions(Map<String, PermissionLevel> perms) {
        this.collectionPermissions = new JsonObject();
        perms.forEach((k, v) -> this.collectionPermissions.add(k, new JsonString(v.name())));
    }

    public void setProjectPermissions(Map<String, PermissionLevel> perms) {
        this.projectPermissions = new JsonObject();
        perms.forEach((k, v) -> this.projectPermissions.add(k, new JsonString(v.name())));
    }

    public void setGlobalPermissions(Set<GlobalPermissionType> perms) {
        this.globalPermissions = new JsonArray();
        perms.forEach(p -> this.globalPermissions.add(new JsonString(p.name())));
    }

    public void setScriptPermissions(Map<String, ScriptPermissionLevel> perms) {
        this.scriptPermissions = new JsonObject();
        perms.forEach((k, v) -> this.scriptPermissions.add(k, new JsonString(v.name())));
    }

    public void setUsername(String username) {
        this.username = username;
    }
}
