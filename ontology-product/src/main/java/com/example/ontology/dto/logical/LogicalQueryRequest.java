package com.example.ontology.dto.logical;

import lombok.Data;
import java.util.Collections;
import java.util.List;

@Data
public class LogicalQueryRequest {
    private String requestId;
    private String objectType;
    private List<String> selectProperties = Collections.emptyList();
    private List<FilterCondition> filters = Collections.emptyList();
    private List<LinkExpansion> expandLinks = Collections.emptyList();

    @Data
    public static class FilterCondition {
        private String field;
        private String operator; // EQ, NE, IN
        private Object value;
    }

    @Data
    public static class LinkExpansion {
        private String linkName;
        private String objectType;
        private List<String> selectProperties = Collections.emptyList();
        private List<FilterCondition> filters = Collections.emptyList();
    }
}
