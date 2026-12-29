# FileInfo

A file or directory as `ProjectFiles.stat` and `ProjectFiles.list` return it: its path, kind (`FILE` or `DIRECTORY`), size
in bytes (`0` for a directory), version and last change in epoch milliseconds (`modified_at`).

## is_directory

Whether the entry is a directory.
