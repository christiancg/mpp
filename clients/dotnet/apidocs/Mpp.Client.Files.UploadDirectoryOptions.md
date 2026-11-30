How `ProjectFiles.UploadDirectoryAsync` uploads a folder.

## UploadDirectoryOptions()
Creates options that upload the folder and leave every other remote file in place.

## DeleteExtra
Whether, once every file is uploaded, the remote files and folders the local folder does not have are deleted, so the remote folder ends up mirroring it. Only the top-most of them are deleted, a folder with what it holds. False by default.
