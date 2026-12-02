package com.example.ontology.dto.logical;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * 业务语义逻辑查询对象
 * @param objectType  业务对象
 * @param filter  过滤条件
 * @param include  包括业务对象
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record LogicalQuery(
        String objectType,
        FilterGroup filter,
        List<String> include,// 起始 Link 名称列表，如 ["dependsOnEquipment"]；为空则按 maxDepth 自动展开出向 Link
        Integer maxDepth,              // 关联展开跳数，默认 1；传 2 可继续展开 Equipment -> ProductionLine
        Boolean includeLinkInstances   // 是否一并输出命中的关系边明细
) {
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record FilterGroup(
            @JsonProperty("and") @JsonAlias("and_") List<FilterCondition> and,
            @JsonProperty("or") @JsonAlias("or_") List<FilterCondition> or
    ) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record FilterCondition(
            String link,
            String property,
            String operator,
            Object value
    ) {}
}