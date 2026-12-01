package org.ccg.mpp.simplejs.host;

import org.ccg.mpp.data.FileKind;

public record FileStat(String path, FileKind kind, long size, long modifiedAt) {
    public boolean isDirectory() {
        return kind == FileKind.DIRECTORY;
    }
}
