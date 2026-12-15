package com.item.platform.exception;

/** Tool 需要 LightRAG workspace，但当前会话尚未选择。 */
public class WorkspaceSelectionRequiredException extends RuntimeException {

    public WorkspaceSelectionRequiredException() {
        super("当前会话尚未选择 LightRAG workspace");
    }
}