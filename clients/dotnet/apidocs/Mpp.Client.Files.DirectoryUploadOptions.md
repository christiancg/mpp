How `ProjectFiles.UploadDirectoryAsync` uploads a directory.

## DirectoryUploadOptions()
Creates options that upload the directory and leave every other remote file in place.

## DeleteExtra
Whether, once every file is uploaded, the remote files and directories the local directory does not have are deleted, so the remote directory ends up mirroring it. Only the top-most of them are deleted, a directory with what it holds. False by default.
