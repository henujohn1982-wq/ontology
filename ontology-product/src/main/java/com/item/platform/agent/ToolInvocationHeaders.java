package com.item.platform.agent;

/** Server-only capability transport. Never put these values in Tool arguments or prompts. */
public final class ToolInvocationHeaders {
    public static final String HEADER = "X-Platform-Tool-Context";
    public static final String METADATA = "toolInvocationContexts";
    public static final String SECURITY_SCHEME = "platformToolContext";
    private ToolInvocationHeaders() { }
}