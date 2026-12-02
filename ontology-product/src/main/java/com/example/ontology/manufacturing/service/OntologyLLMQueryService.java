package com.example.ontology.manufacturing.service;

import com.example.ontology.dto.logical.LogicalQuery;
import com.example.ontology.model.OntologySchema;
import com.example.ontology.model.OntologySchema.*;
import com.example.ontology.service.common.LLMService;
import com.example.ontology.util.JsonUtils;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 业务意图理解Service
 */
@Slf4j
@Service
public class OntologyLLMQueryService {

    private static final Set<String> ALLOWED_OPERATORS = Set.of("eq", "neq", "in", "gt", "lt");
    private static final Pattern JSON_CODE_BLOCK = Pattern.compile("\\A```(?:json)?\\h*\\R(.*?)\\R```\\z",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private final ObjectMapper objectMapper = new ObjectMapper();
    @Autowired
    private LLMService llmService;


    /**
     * 第一步裁剪：按用户角色过滤可用本体定义（Object / Property / Link / Rule / Action）
     */
    private String buildAllowedDefinitionsPrompt(OntologySchema ontologySchema,List<String> userRole) {
        List<ObjectSchema> visibleObjects = ontologySchema.objects();

        Set<String> visibleObjectNames = visibleObjects.stream()
                .map(OntologySchema.ObjectSchema::name)
                .collect(Collectors.toSet());

        StringBuilder sb = new StringBuilder();
        sb.append("领域: ").append(ontologySchema.domain())
                .append(" | 本体版本: ").append(ontologySchema.ontologyVersion())
                .append(" | 当前角色: ").append(JsonUtils.toJson(userRole)).append("\n\n ");

        sb.append("【可用对象与属性】\n");
        for (ObjectSchema obj : visibleObjects) {
            sb.append("- Object ").append(obj.name())
                    .append(" (主键: ").append(obj.primaryKey()).append("): ")
                    .append(obj.description()).append("\n");

            for (PropertySchema prop : obj.properties()) {
                sb.append("    * ").append(prop.name())
                        .append(" [").append(prop.type()).append(", 来源:").append(prop.source())
                        .append("]");
                if (prop.values()!= null && !prop.values().isEmpty()) {
                    sb.append(" 可选值=").append(prop.values());
                }
                sb.append("：").append(prop.description()).append(" \n");
            }
        }

        sb.append("\n【可用 Link 关系】\n");
        for (LinkSchema link : ontologySchema.links()) {
            if (visibleObjectNames.contains(link.from()) && visibleObjectNames.contains(link.to())) {
                sb.append("- ").append(link.name())
                        .append(": ").append(link.from()).append(" -> ").append(link.to())
                        .append(" (").append(link.cardinality()).append(") - ").append(link.description()).append("\n");
            }
        }

        sb.append("\n【生效业务规则】\n");
        for (RuleSchema rule : ontologySchema.rules()) {
            sb.append("- ").append(rule.ruleId()).append(" (").append(rule.version()).append("): ")
                    .append(rule.description()).append("\n");
        }

        sb.append("\n【可用 Action（本步骤仅生成查询逻辑请求，不直接执行写操作）】\n");
        for (ActionSchema action : ontologySchema.actions()) {

                sb.append("- ").append(action.name()).append(": ").append(action.description())
                        .append(" (需审批: ").append(action.requiresApproval())
                        .append(", 审批角色: ").append(action.approvalRole()).append(")\n");

        }

        return sb.toString();
    }

    /**
     * 第二步生成：基于权限过滤后的本体定义生成声明式逻辑查询请求
     */
    public LogicalQuery generateLogicalQuery(OntologySchema ontologySchema,List<String> userRole,String userQuery) {
        String allowedDefinitions = buildAllowedDefinitionsPrompt(ontologySchema,userRole);
        String systemPrompt = """
            你是企业本体（Ontology）运行时中的【业务查询意图生成器】。
            你的任务是根据【当前任务可用的本体对象、属性与 Link 定义与规则】，将用户的自然语言请求转换为结构化的【逻辑查询请求】，禁止编造未定义的字段、关系或枚举值，严格按示例JSON格式对象输出。

            核心执行原则：
            * 只输出查询阶段的逻辑请求，顶层必须包含且仅包含objectType、filter、include、maxDepth、includeLinkInstances；当请求同时包含“查询/排查”与“创建/派单/变更”时，本步骤仅聚焦于查询所需对象、关联与规则条件。
            * 严格依据当前可用的本体定义生成查询，不得编造未定义的 Object、Property、Link 或枚举值，也不要输出底层 SQL。
            * 过滤主对象自身属性时省略 `link`（或设为 `null`）；过滤关联对象属性时必须填写本体中真实存在的 `link` 名称。
            * 支持通用关联展开与关系输出：
              - include 填入首跳需要展开的 `link` 名称列表；
              - maxDepth 必须为整数，表示从主对象出发最多允许遍历的 Link 数。仅需首跳时取 1，恰好两跳时取 2，需要更多跳时按实际跳数取值，无法确定所需跳数时，默认取 2。
              - includeLinkInstances 必须为 JSON 布尔值。需要返回关联实例和关系边时取 true，其余情况取 false。。
            * 规则判定条件必须体现在过滤条件或后续规则评估意图上，不得擅自放宽或改写规则边界。
            * 只生成查询阶段的逻辑请求。SQL 和写工单 Action 均不得出现在输出中。
            
            当前任务可用的本体定义与规则：
            %s

            查询示例：
            用户输入：找出受设备故障影响的生产订单。
            输出：
            {
              "objectType": "ProductionOrder",
              "filter": {
                "and": [
                  {
                    "link": "dependsOnEquipment",
                    "property": "status",
                    "operator": "eq",
                    "value": "故障停机"
                  },
                  {
                    "property": "status",
                    "operator": "neq",
                    "value": "已完成"
                  }
                ]
              },
              "include": ["dependsOnEquipment"]
            }
            """.formatted(allowedDefinitions);
        log.info("systemPrompt:{}",systemPrompt);
        LogicalQuery  query = llmService.chat(systemPrompt,userQuery,LogicalQuery.class);
        return query;

    }
}
