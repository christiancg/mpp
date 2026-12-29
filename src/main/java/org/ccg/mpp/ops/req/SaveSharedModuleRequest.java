package org.ccg.mpp.ops.req;

import java.util.List;
import org.ccg.mpp.ops.OperationType;

public class SaveSharedModuleRequest extends VersionedDefinitionRequest {
    private String name;
    private String source;
    private String description;
    private boolean allProjects;
    private List<String> projects;

    public SaveSharedModuleRequest() {
        super(OperationType.SAVE_SHARED_MODULE, null, null);
    }

    public SaveSharedModuleRequest(String name, String source) {
        this();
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

    public boolean isAllProjects() {
        return allProjects;
    }

    public void setAllProjects(boolean allProjects) {
        this.allProjects = allProjects;
    }

    public List<String> getProjects() {
        return projects;
    }

    public void setProjects(List<String> projects) {
        this.projects = projects;
    }
}
