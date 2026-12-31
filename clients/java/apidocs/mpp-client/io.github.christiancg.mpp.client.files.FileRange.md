One window of a file, as `ProjectFiles.readRange` and `readTextRange` read it. Two windows are equal when their bytes
and every other component are.

@param path the file's normalised path
@param version the file's version when the window was read
@param sizeBytes the whole file's size in bytes
@param offset where the window starts, in bytes
@param content the window's bytes, copied
@param eof whether the window reaches the end of the file

## content()

@return a copy of the window's bytes; empty when the offset is past the end

## length()

@return how many bytes the window holds

## text()

@return the window's bytes decoded as UTF-8
