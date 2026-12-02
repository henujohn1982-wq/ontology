package com.example.ontology.request;

import lombok.Data;

import java.util.List;

@Data
public class UserRequest {
    private String requestId;
    /**
     * 身份
     */
    private Principal principal;
    /**
     * 任务信息
     */
    private TaskContext taskContext;

    @Data
    public static class Principal {
        private String userId;
        private List<String> roles;
        private String department;
    }

    @Data
    public static class TaskContext {
        private String domain;
        private String userQuery;
        /**
         * 关键字
         */
        private List<String> intentKeywords;
    }
}