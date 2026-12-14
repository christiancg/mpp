package io.github.christiancg.mpp.client.resources;

public enum ResourceKind {
    CONFIG("config"), SECRET("secret"), SERVICE("service");

    private final String wireName;

    ResourceKind(String wireName) {
        this.wireName = wireName;
    }

    public String wireName() {
        return wireName;
    }
}
