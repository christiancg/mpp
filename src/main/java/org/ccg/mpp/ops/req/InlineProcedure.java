package org.ccg.mpp.ops.req;

public class InlineProcedure {
    private String name;
    private String source;
    private String description;
    private Boolean enabled;
    private Long ifVersion;

    public InlineProcedure() {
    }

    public InlineProcedure(String name, String source) {
        this.name = name;
        this.source = source;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public boolean isEnabled() {
        return enabled == null || enabled;
    }

    public void setEnabled(Boolean enabled) {
        this.enabled = enabled;
    }

    public Long getIfVersion() {
        return ifVersion;
    }

    public void setIfVersion(Long ifVersion) {
        this.ifVersion = ifVersion;
    }

    public SaveProcedureRequest toSaveProcedureRequest(String projectName) {
        final var request = new SaveProcedureRequest(projectName, name, source);
        request.setDescription(description);
        request.setEnabled(isEnabled());
        request.setIfVersion(ifVersion);
        return request;
    }
}
