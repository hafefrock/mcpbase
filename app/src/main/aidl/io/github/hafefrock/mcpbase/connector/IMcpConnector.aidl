package io.github.hafefrock.mcpbase.connector;

import io.github.hafefrock.mcpbase.connector.IMcpToolListListener;
import io.github.hafefrock.mcpbase.connector.IMcpToolResultCallback;

/** Versioned Binder contract implemented by an external connector app. */
interface IMcpConnector {
    int getContractVersion();
    String listTools();
    String getStatus();
    void callTool(String requestId, String toolName, String argumentsJson, IMcpToolResultCallback callback);
    boolean cancelTool(String requestId);
    void registerToolListListener(IMcpToolListListener listener);
    void unregisterToolListListener(IMcpToolListListener listener);
}
