package org.ccg.mpp.fs;

import org.ccg.mpp.config.Globals;

public enum PagePlacement {
    APPEND, VACUUM_THEN_APPEND, RELOCATE;

    public static PagePlacement forUpdate(long liveBefore, long fileLength, int lineLength, long maxPageBytes) {
        if (fileLength + lineLength <= maxPageBytes) {
            return APPEND;
        }
        return liveBytesAdmit(liveBefore, lineLength, maxPageBytes)
                && isVacuumable(liveBefore, fileLength, maxPageBytes) ? VACUUM_THEN_APPEND : RELOCATE;
    }

    public static PagePlacement forStay(long liveBytes, long fileLength, long appendedBytes, long maxPageBytes) {
        if (fileLength + appendedBytes <= maxPageBytes) {
            return APPEND;
        }
        return isVacuumable(liveBytes, fileLength, maxPageBytes) ? VACUUM_THEN_APPEND : APPEND;
    }

    public static PagePlacement forCompactStay(long liveBytes, long fileLength, long appendedBytes, long maxPageBytes) {
        if (fileLength - liveBytes >= Math.max(compactFloor(maxPageBytes), liveBytes)) {
            return VACUUM_THEN_APPEND;
        }
        return forStay(liveBytes, fileLength, appendedBytes, maxPageBytes);
    }

    static long compactFloor(long maxPageBytes) {
        return Math.min(quarterOf(maxPageBytes), Globals.COMPACT_STAY_DEAD_FLOOR);
    }

    public static boolean acceptsInsert(long liveBytes, long fileLength, long insertedBytes, long maxPageBytes) {
        return liveBytesAdmit(liveBytes, insertedBytes, maxPageBytes)
                && (fileLength + insertedBytes <= maxPageBytes || isVacuumable(liveBytes, fileLength, maxPageBytes));
    }

    public static boolean liveBytesAdmit(long liveBytes, long insertedBytes, long maxPageBytes) {
        return liveBytes + insertedBytes <= maxPageBytes;
    }

    public static boolean vacuumsAfterWrite(long liveAfter, long fileLength, long maxPageBytes) {
        return fileLength > 0
                && (liveAfter <= 0 || fileLength - liveAfter >= Math.max(compactFloor(maxPageBytes), liveAfter));
    }

    public static boolean vacuumsAfterDelete(long liveAfter, long fileLength, long maxPageBytes) {
        return vacuumsAfterWrite(liveAfter, fileLength, maxPageBytes)
                || fileLength > 0 && isVacuumable(liveAfter, fileLength, maxPageBytes);
    }

    private static boolean isVacuumable(long liveBytes, long fileLength, long maxPageBytes) {
        return fileLength - liveBytes >= quarterOf(maxPageBytes);
    }

    private static long quarterOf(long maxPageBytes) {
        return maxPageBytes / Globals.PAGE_VACUUM_DEAD_DIVISOR;
    }
}
