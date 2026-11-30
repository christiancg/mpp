package org.ccg.mpp.simplejs.host;

public record FileRead(byte[] bytes, String version, long size) {
}
