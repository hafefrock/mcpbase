package io.github.hafefrock.mcpbase.connector;

/** Called once for a completed tool request; resultJson uses the connector contract v1 envelope. */
interface IMcpToolResultCallback {
    void onToolResult(String requestId, String resultJson);
}
