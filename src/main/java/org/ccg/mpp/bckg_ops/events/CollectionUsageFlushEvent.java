package org.ccg.mpp.bckg_ops.events;

import java.util.Objects;

public class CollectionUsageFlushEvent extends Event {
    public CollectionUsageFlushEvent() {
        super(EventType.UPDATED);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o)
            return true;
        if (!(o instanceof CollectionUsageFlushEvent))
            return false;
        return super.equals(o);
    }

    @Override
    public int hashCode() {
        return Objects.hash(getType(), getClass());
    }

    @Override
    public String toString() {
        return "CollectionUsageFlushEvent(super=" + super.toString() + ")";
    }
}
