package io.github.christiancg.mpp.client.files;

public record FileWritten(String path, String version, long sizeBytes) {
}
