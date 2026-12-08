package org.ccg.mpp.data;

import java.util.Objects;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.internal.JsonSizeEstimator;

public class DbEntry extends JsonDocumentEntry {
    private static final int ENCODE_SIZE_HINT = 1024;
    private static final int ESTIMATED_PRESIZE_ABOVE = 64 * 1024;
    private long page;
    private long version;

    public static DbEntry fromJsonObject(String projectName, String collectionName, JsonObject jsonObject) {
        final var entry = new DbEntry();
        entry.setProjectName(projectName);
        entry.setCollectionName(collectionName);
        entry.setData(jsonObject);
        entry.set_id(
                jsonObject.has(Globals.PK_FIELD) ? jsonObject.get(Globals.PK_FIELD).asJsonString().getValue() : null);
        return entry;
    }

    public static DbEntry fromString(String projectName, String collectionName, String wholeEntryFromFile) {
        final var entry = new DbEntry();
        entry.setProjectName(projectName);
        entry.setCollectionName(collectionName);
        final var data = eJson.fromJson(wholeEntryFromFile, JsonObject.class);
        entry.setData(data);
        entry.set_id(data.has(Globals.PK_FIELD) ? data.get(Globals.PK_FIELD).asJsonString().getValue() : null);
        return entry;
    }

    public static DbEntry fromBytes(String projectName, String collectionName, byte[] utf8, int start, int end) {
        final var entry = new DbEntry();
        entry.setProjectName(projectName);
        entry.setCollectionName(collectionName);
        final var data = eJson.fromJson(utf8, start, end, JsonObject.class);
        entry.setData(data);
        entry.set_id(data.has(Globals.PK_FIELD) ? data.get(Globals.PK_FIELD).asJsonString().getValue() : null);
        return entry;
    }

    public int byteSize() {
        if (getData() == null) {
            return 0;
        }
        if (rememberedEncodedLength() < 0) {
            encodeLine();
        }
        return rememberedEncodedLength();
    }

    public byte[] encodeLine() {
        stampId();
        final var line = eJson.toJsonLine(getData(), encodeSizeHint(), Globals.NEWLINE);
        rememberEncodedLength(line.length);
        return line;
    }

    private int encodeSizeHint() {
        if (rememberedEncodedLength() > 0) {
            return rememberedEncodedLength();
        }
        final var estimate = JsonSizeEstimator.estimate(getData());
        if (estimate <= ESTIMATED_PRESIZE_ABOVE) {
            return ENCODE_SIZE_HINT;
        }
        return (int) Math.min(estimate + estimate / 8 + Globals.NEWLINE.length(), Integer.MAX_VALUE);
    }

    public long getPage() {
        return page;
    }

    public void setPage(long page) {
        this.page = page;
    }

    public long getVersion() {
        return version;
    }

    public void setVersion(long version) {
        this.version = version;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o)
            return true;
        if (!(o instanceof DbEntry that))
            return false;
        return page == that.page && getPreviousByteSize() == that.getPreviousByteSize()
                && Objects.equals(get_id(), that.get_id()) && Objects.equals(getProjectName(), that.getProjectName())
                && Objects.equals(getCollectionName(), that.getCollectionName())
                && Objects.equals(getData(), that.getData());
    }

    @Override
    public int hashCode() {
        return Objects.hash(get_id(), getProjectName(), getCollectionName(), getData(), page, getPreviousByteSize());
    }

    @Override
    public String toString() {
        return "DbEntry(id=" + get_id() + ", projectName=" + getProjectName() + ", collectionName="
                + getCollectionName() + ", data=" + getData() + ", page=" + page + ", previousByteSize="
                + getPreviousByteSize() + ")";
    }
}
