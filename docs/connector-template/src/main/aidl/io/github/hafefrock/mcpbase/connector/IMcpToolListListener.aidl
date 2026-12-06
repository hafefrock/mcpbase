package io.github.hafefrock.mcpbase.connector;

/** Signals that listTools() has changed; consumers should fetch and validate a fresh descriptor. */
interface IMcpToolListListener {
    void onToolListChanged();
}
