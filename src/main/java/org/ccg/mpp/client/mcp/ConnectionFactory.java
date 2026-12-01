package org.ccg.mpp.client.mcp;

import org.ccg.mpp.client.Connection;

@FunctionalInterface
public interface ConnectionFactory {
    Connection open(String password);
}
