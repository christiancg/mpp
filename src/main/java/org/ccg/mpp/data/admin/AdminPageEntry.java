package org.ccg.mpp.data.admin;

import java.util.Objects;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;

public class AdminPageEntry extends DbEntry {
    public static String pagesCollectionName(String projectName, String collName) {
        return projectName + "_" + collName;
    }

    private static final String PAGE_FIELD = "page";
    private static final String DOCUMENT_COUNT_FIELD = "documentCount";
    private static final String SIZE_BYTES_FIELD = "sizeBytes";
    private long page;
    private int documentCount;
    private long sizeBytes;
    private long storagePage;

    public AdminPageEntry(String projectName, String collectionName) {
        this(projectName, collectionName, 0L);
    }

    public AdminPageEntry(String projectName, String collectionName, long page) {
        setProjectName(Globals.ADMIN_PAGES_PROJECT_NAME);
        setCollectionName(pagesCollectionName(projectName, collectionName));
        this.page = page;
        set_id(buildId(projectName, collectionName, page));
        setData(new JsonObject());
        syncData();
    }

    public static AdminPageEntry fromJsonObject(String projectName, String collName, JsonObject object) {
        final var result = new AdminPageEntry(projectName, collName);
        result.setData(object);
        final var id = object.get(Globals.PK_FIELD).asJsonString().getValue();
        result.set_id(id);
        result.page = object.get(PAGE_FIELD).asJsonNumber().getValue().longValue();
        result.documentCount = object.get(DOCUMENT_COUNT_FIELD).asJsonNumber().getValue().intValue();
        result.sizeBytes = object.get(SIZE_BYTES_FIELD).asJsonNumber().getValue().longValue();
        result.syncData();
        return result;
    }

    public static String buildId(String projectName, String collName, long page) {
        return projectName + Globals.COLL_IDENTIFIER_SEPARATOR + collName + Globals.COLL_IDENTIFIER_SEPARATOR + page;
    }

    @Override
    public void setPage(long page) {
        this.page = page;
        syncData();
    }

    public void setDocumentCount(int documentCount) {
        this.documentCount = documentCount;
        syncField(DOCUMENT_COUNT_FIELD, documentCount);
    }

    public void setSizeBytes(long sizeBytes) {
        this.sizeBytes = sizeBytes;
        syncField(SIZE_BYTES_FIELD, sizeBytes);
    }

    private void syncField(String field, double value) {
        final var data = getData();
        if (data == null) {
            return;
        }
        data.add(field, new JsonNumber(value));
        setData(data);
    }

    private void syncData() {
        final var data = getData();
        if (data == null) {
            return;
        }
        data.addProperty(PAGE_FIELD, page);
        data.addProperty(DOCUMENT_COUNT_FIELD, documentCount);
        data.addProperty(SIZE_BYTES_FIELD, sizeBytes);
        setData(data);
    }

    @Override
    public long getPage() {
        return page;
    }

    public int getDocumentCount() {
        return documentCount;
    }

    public long getStoragePage() {
        return storagePage;
    }

    public void setStoragePage(long storagePage) {
        this.storagePage = storagePage;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o)
            return true;
        if (!(o instanceof AdminPageEntry that))
            return false;
        if (!super.equals(o))
            return false;
        return page == that.page && documentCount == that.documentCount && sizeBytes == that.sizeBytes;
    }

    @Override
    public int hashCode() {
        return Objects.hash(super.hashCode(), page, documentCount, sizeBytes);
    }

    @Override
    public String toString() {
        return "AdminPageEntry(super=" + super.toString() + ", page=" + page + ", documentCount=" + documentCount
                + ", sizeBytes=" + sizeBytes + ")";
    }
}
