package io.github.christiancg.mpp.client.resources;

public enum ResourceKind {
    CONFIG, SECRET, SERVICE;

    public String wireName() {
        return name();
    }
}
