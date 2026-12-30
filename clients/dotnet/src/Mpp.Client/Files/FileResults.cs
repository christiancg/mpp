using System;

namespace Mpp.Client.Files;

public sealed record FileWritten(string Path, string Version, long SizeBytes);

public sealed record FileRange(string Path, string Version, long SizeBytes, long Offset, ReadOnlyMemory<byte> Content, bool Eof);

public sealed record FileTextRange(string Path, string Version, long SizeBytes, long Offset, string Content, bool Eof);

public sealed record FileInfo(string Path, FileKind Kind, long SizeBytes, string Version, DateTimeOffset UpdatedAt);

public sealed record FileMoved(string Path, string Version, long MovedCount);

public sealed record DirectoryCreated(string Path, string Version, long CreatedCount);

public sealed record DirectoryUploadResult(long UploadedCount, long DeletedCount);
