package org.ccg.mpp.bckg_ops.events;

import java.util.Objects;

public class CollectionUsageCleanupEvent extends Event {
    public CollectionUsageCleanupEvent() {
        super(EventType.DELETED);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o)
            return true;
        if (!(o instanceof CollectionUsageCleanupEvent))
            return false;
        return super.equals(o);
    }

    @Override
    public int hashCode() {
        return Objects.hash(getType(), getClass());
    }

    @Override
    public String toString() {
        return "CollectionUsageCleanupEvent(super=" + super.toString() + ")";
    }
}
