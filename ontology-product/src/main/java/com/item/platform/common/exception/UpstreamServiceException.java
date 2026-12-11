package com.item.platform.common.exception;

/**
 * 表示知识查询或企业微信等下游服务调用失败。
 */
public class UpstreamServiceException extends RuntimeException {

    /**
     * 创建下游服务异常。
     *
     * @param message 内部诊断信息
     */
    public UpstreamServiceException(String message) {
        super(message);
    }

    /**
     * 创建带原始原因的下游服务异常。
     *
     * @param message 内部诊断信息
     * @param cause 原始异常
     */
    public UpstreamServiceException(String message, Throwable cause) {
        super(message, cause);
    }
}
