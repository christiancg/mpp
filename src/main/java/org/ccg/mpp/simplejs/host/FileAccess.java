package org.ccg.mpp.simplejs.host;

import java.util.List;
import java.util.function.LongConsumer;
import org.ccg.mpp.data.FileWriteMode;

public interface FileAccess {
    FileRead read(String path, LongConsumer chargeWindow);

    void write(String path, byte[] content, FileWriteMode mode);

    FileStat stat(String path);

    List<FileStat> list(String path, boolean recursive);

    int makeDirectory(String path, boolean recursive);

    void delete(String path, boolean recursive);

    void move(String from, String to, boolean overwrite);

    boolean permits(String path, boolean write);
}
