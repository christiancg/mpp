package org.ccg.mpp.data;

import java.util.Objects;

public class IndexedDbEntry extends JsonDocumentEntry {
    private PkIndexEntry index;
    private long version;

    public DbEntry toDbEntry() {
        final var entry = new DbEntry();
        entry.set_id(get_id());
        entry.setProjectName(getProjectName());
        entry.setCollectionName(getCollectionName());
        entry.setData(getData());
        if (index != null) {
            entry.setPage(index.getPage());
            entry.rememberEncodedLength(Math.toIntExact(index.getLength()));
        }
        entry.setVersion(version);
        entry.setPreviousByteSize(getPreviousByteSize());
        return entry;
    }

    public PkIndexEntry getIndex() {
        return index;
    }

    public void setIndex(PkIndexEntry index) {
        this.index = index;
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
        if (!(o instanceof IndexedDbEntry that))
            return false;
        return getPreviousByteSize() == that.getPreviousByteSize() && Objects.equals(get_id(), that.get_id())
                && Objects.equals(getProjectName(), that.getProjectName())
                && Objects.equals(getCollectionName(), that.getCollectionName())
                && Objects.equals(getData(), that.getData()) && Objects.equals(index, that.index);
    }

    @Override
    public int hashCode() {
        return Objects.hash(get_id(), getProjectName(), getCollectionName(), getData(), index, getPreviousByteSize());
    }

    @Override
    public String toString() {
        return "IndexedDbEntry(id=" + get_id() + ", projectName=" + getProjectName() + ", collectionName="
                + getCollectionName() + ", data=" + getData() + ", index=" + index + ", previousByteSize="
                + getPreviousByteSize() + ")";
    }
}
