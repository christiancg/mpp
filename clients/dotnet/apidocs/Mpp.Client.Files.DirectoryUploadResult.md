What uploading a directory did.

@param UploadedCount how many files were uploaded
@param DeletedCount how many remote files and directories were deleted because the local directory does not have them; always 0 without `DeleteExtra`

## DirectoryUploadResult(long, long)
Creates the result.

@param UploadedCount how many files were uploaded
@param DeletedCount how many remote files and directories were deleted because the local directory does not have them; always 0 without `DeleteExtra`

## DeletedCount
How many remote files and directories were deleted because the local directory does not have them, the contents of a deleted directory included; always 0 without `DeleteExtra`.

## UploadedCount
How many files were uploaded.
