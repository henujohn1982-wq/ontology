package com.example.ontology.dto.logical;

import lombok.Builder;
import lombok.Data;
import java.util.List;
import java.util.Map;

@Data
@Builder
public class LogicalQueryResult {
    private String requestId;
    private String targetObjectType;
    private int totalCount;
    private List<Map<String, Object>> records;
}
