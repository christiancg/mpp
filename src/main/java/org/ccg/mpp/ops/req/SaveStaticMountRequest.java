package org.ccg.mpp.ops.req;

import org.ccg.mpp.ops.OperationType;

public class SaveStaticMountRequest extends VersionedDefinitionRequest {
    private String name;
    private String pathPrefix;
    private String directory;
    private String indexFile;
    private String fallbackFile;
    private String cacheControl;
    private Boolean serveHidden;
    private String description;

    @SuppressWarnings("unused")
    public SaveStaticMountRequest() {
        super(OperationType.SAVE_STATIC_MOUNT, null, null);
    }

    public SaveStaticMountRequest(String projectName, String name, String pathPrefix, String directory) {
        super(OperationType.SAVE_STATIC_MOUNT, projectName, null);
        this.name = name;
        this.pathPrefix = pathPrefix;
        this.directory = directory;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getPathPrefix() {
        return pathPrefix;
    }

    public void setPathPrefix(String pathPrefix) {
        this.pathPrefix = pathPrefix;
    }

    public String getDirectory() {
        return directory;
    }

    public void setDirectory(String directory) {
        this.directory = directory;
    }

    public String getIndexFile() {
        return indexFile;
    }

    public void setIndexFile(String indexFile) {
        this.indexFile = indexFile;
    }

    public String getFallbackFile() {
        return fallbackFile;
    }

    public void setFallbackFile(String fallbackFile) {
        this.fallbackFile = fallbackFile;
    }

    public String getCacheControl() {
        return cacheControl;
    }

    public void setCacheControl(String cacheControl) {
        this.cacheControl = cacheControl;
    }

    public boolean isServeHidden() {
        return serveHidden != null && serveHidden;
    }

    public void setServeHidden(Boolean serveHidden) {
        this.serveHidden = serveHidden;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }
}
