package com.example.ontology.service.orderproduct;
import com.example.ontology.dto.logical.LogicalQueryRequest;
import com.example.ontology.dto.logical.LogicalQueryResult;
import com.example.ontology.dto.logical.LogicalQueryRequest.*;
import com.example.ontology.model.OntologySchema;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.stereotype.Service;

import java.util.*;

import static com.example.ontology.util.CollectionUtils.parseJsonMap;
import static com.example.ontology.util.CollectionUtils.toStringList;
import static com.example.ontology.util.StringUtils.textValue;

@Slf4j
@Service
public class Neo4jInstanceQueryExecutor {
    @Autowired
    private Neo4jClient neo4jClient;

    public LogicalQueryResult validateAndExecute(LogicalQueryRequest query, OntologySchema availableDef) {


        // 2. 构建参数化 Cypher 与参数映射
        Map<String, Object> params = new LinkedHashMap<>();
        String cypher = buildParameterizedCypher(query, params);
        log.info("Executing validated Cypher: {} | params: {}", cypher, params);

        // 3. 执行 Neo4j 实例查询
        Collection<Map<String, Object>> rows = neo4jClient.query(cypher)
                .bindAll(params)
                .fetch()
                .all();

        List<Map<String, Object>> records = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            if (row.get("root") instanceof Map<?, ?> rootMap) {
                Map<String, Object> cleanRoot = new LinkedHashMap<>();
                rootMap.forEach((k, v) -> cleanRoot.put(String.valueOf(k), v));
                item.putAll(cleanRoot);
            }
            if (row.containsKey("expanded")) {
                item.put(query.getExpandLinks().get(0).getLinkName(), row.get("expanded"));
            }
            records.add(item);
        }

        return LogicalQueryResult.builder()
                .requestId(query.getRequestId())
                .targetObjectType(query.getObjectType())
                .totalCount(records.size())
                .records(records)
                .build();
    }

    private String buildParameterizedCypher(LogicalQueryRequest query, Map<String, Object> params) {
        String rootAlias = "n";
        // 已通过白名单校验，Label 安全拼接
        StringBuilder sb = new StringBuilder();
        sb.append("MATCH (").append(rootAlias).append(":`").append(query.getObjectType()).append("`) ");

        List<String> whereClauses = new ArrayList<>();
        appendFilters(rootAlias, query.getFilters(), whereClauses, params, "r_p");

        boolean hasExpansion = query.getExpandLinks() != null && !query.getExpandLinks().isEmpty();
        if (hasExpansion) {
            LinkExpansion exp = query.getExpandLinks().get(0);
            String expAlias = "m";
            // 约定：本体 linkName 如 dependsOnEquipment 映射为 Neo4j 关系类型 DEPENDS_ON_EQUIPMENT
            String relType = toNeo4jRelType(exp.getLinkName());
            sb.append("MATCH (").append(rootAlias).append(")-[:`").append(relType).append("`]->(")
                    .append(expAlias).append(":`").append(exp.getObjectType()).append("`) ");

            appendFilters(expAlias, exp.getFilters(), whereClauses, params, "e_p");
        }

        if (!whereClauses.isEmpty()) {
            sb.append("WHERE ").append(String.join(" AND ", whereClauses)).append(" ");
        }

        sb.append("RETURN {");
        List<String> rootProps = query.getSelectProperties().isEmpty()
                ? List.of("orderId", "status")
                : query.getSelectProperties();
        List<String> rootProjections = new ArrayList<>();
        for (String prop : rootProps) {
            rootProjections.add("`" + prop + "`: " + rootAlias + ".`" + prop + "`");
        }
        sb.append(String.join(", ", rootProjections)).append("} AS root");

        if (hasExpansion) {
            LinkExpansion exp = query.getExpandLinks().get(0);
            String expAlias = "m";
            List<String> expProps = exp.getSelectProperties().isEmpty()
                    ? List.of("equipmentId", "status")
                    : exp.getSelectProperties();
            List<String> expProjections = new ArrayList<>();
            for (String prop : expProps) {
                expProjections.add("`" + prop + "`: " + expAlias + ".`" + prop + "`");
            }
            sb.append(", collect(DISTINCT {").append(String.join(", ", expProjections)).append("}) AS expanded");
        }

        return sb.toString();
    }

    private void appendFilters(
            String alias,
            List<FilterCondition> filters,
            List<String> whereClauses,
            Map<String, Object> params,
            String prefix
    ) {
        if (filters == null) {
            return;
        }
        int idx = 0;
        for (FilterCondition f : filters) {
            String paramName = prefix + "_" + (idx++);
            String propExpr = alias + ".`" + f.getField() + "`";
            String op = f.getOperator().toUpperCase();
            switch (op) {
                case "EQ" -> {
                    whereClauses.add(propExpr + " = $" + paramName);
                    params.put(paramName, f.getValue());
                }
                case "NE" -> {
                    whereClauses.add(propExpr + " <> $" + paramName);
                    params.put(paramName, f.getValue());
                }
                case "IN" -> {
                    whereClauses.add(propExpr + " IN $" + paramName);
                    params.put(paramName, f.getValue());
                }
                default -> throw new IllegalArgumentException("Unsupported operator: " + op);
            }
        }
    }
    private Optional<String> queryOntologyVersion(String domain) {
        String cypher = """
                MATCH (d:DomainMeta {code: $domain})
                RETURN d.version AS version
                """;
        return neo4jClient.query(cypher)
                .bind(domain).to("domain")
                .fetchAs(String.class)
                .one();
    }

    private List<OntologySchema.ObjectSchema> queryObjectsFromNeo4j(String domain) {
        String cypher = """
                MATCH (:DomainMeta {code: $domain})-[:HAS_OBJECT]->(o:ObjectMeta)
                OPTIONAL MATCH (o)-[:HAS_PROPERTY]->(p:PropertyMeta)
                RETURN o.name AS objName,
                       o.domain AS objDomain,
                       o.description AS objDesc,
                       o.primaryKey AS primaryKey,
                       o.allowedRoles AS allowedRoles,
                       collect(
                         CASE WHEN p IS NOT NULL THEN {
                           name: p.name,
                           type: p.type,
                           source: p.source,
                           description: p.description,
                           category: p.category,
                           values: p.values,
                           allowedRoles: p.allowedRoles
                         } ELSE null END
                       ) AS props
                """;
        Collection<Map<String, Object>> rows = neo4jClient.query(cypher)
                .bind(domain).to("domain")
                .fetch()
                .all();

        List<OntologySchema.ObjectSchema> objects = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            objects.add(OntologySchema.ObjectSchema.builder()
                    .name(textValue(row.get("objName")))
                    .domain(textValue(row.get("objDomain")))
                    .description(textValue(row.get("objDesc")))
                    .primaryKey(textValue(row.get("primaryKey")))
                    .allowedRoles(toStringList(row.get("allowedRoles")))
                    .properties(toPropertySchemas(row.get("props")))
                    .build());
        }
        return objects;
    }

    private List<OntologySchema.PropertySchema> toPropertySchemas(Object rawProps) {
        if (!(rawProps instanceof List<?> rawList)) {
            return List.of();
        }
        List<OntologySchema.PropertySchema> properties = new ArrayList<>();
        for (Object item : rawList) {
            if (!(item instanceof Map<?, ?> propMap) || propMap.get("name") == null) {
                continue;
            }
            properties.add(OntologySchema.PropertySchema.builder()
                    .name(textValue(propMap.get("name")))
                    .type(textValue(propMap.get("type")))
                    .source(textValue(propMap.get("source")))
                    .description(textValue(propMap.get("description")))
                    .category(textValue(propMap.get("category")))
                    .values(toStringList(propMap.get("values")))
                    .allowedRoles(toStringList(propMap.get("allowedRoles")))
                    .build());
        }
        return properties;
    }

    private List<OntologySchema.LinkSchema> queryLinksFromNeo4j(String domain) {
        String cypher = """
                MATCH (:DomainMeta {code: $domain})-[:HAS_LINK]->(l:LinkMeta)
                OPTIONAL MATCH (l)-[:FROM_OBJECT]->(fromObj:ObjectMeta)
                OPTIONAL MATCH (l)-[:TO_OBJECT]->(toObj:ObjectMeta)
                RETURN l.name AS name,
                       l.domain AS domain,
                       fromObj.name AS fromObjName,
                       toObj.name AS toObjName,
                       l.cardinality AS cardinality,
                       l.description AS description
                """;
        return new ArrayList<>(neo4jClient.query(cypher)
                .bind(domain).to("domain")
                .fetchAs(OntologySchema.LinkSchema.class)
                .mappedBy((typeSystem, record) -> OntologySchema.LinkSchema.builder()
                        .name(record.get("name").asString(null))
                        .domain(record.get("domain").asString(null))
                        .from(record.get("fromObjName").asString(null))
                        .to(record.get("toObjName").asString(null))
                        .cardinality(record.get("cardinality").asString(null))
                        .description(record.get("description").asString(null))
                        .build())
                .all());
    }

    private List<OntologySchema.RuleSchema> queryRulesFromNeo4j(String domain) {
        String cypher = """
                MATCH (:DomainMeta {code: $domain})-[:HAS_RULE]->(r:RuleMeta)
                RETURN r.ruleId AS ruleId,
                       r.domain AS domain,
                       r.version AS version,
                       r.description AS description
                """;
        return new ArrayList<>(neo4jClient.query(cypher)
                .bind(domain).to("domain")
                .fetchAs(OntologySchema.RuleSchema.class)
                .mappedBy((typeSystem, record) -> OntologySchema.RuleSchema.builder()
                        .ruleId(record.get("ruleId").asString(null))
                        .domain(record.get("domain").asString(null))
                        .version(record.get("version").asString(null))
                        .description(record.get("description").asString(null))
                        .build())
                .all());
    }

    private List<OntologySchema.ActionSchema> queryActionsFromNeo4j(String domain) {
        String cypher = """
                MATCH (:DomainMeta {code: $domain})-[:HAS_ACTION]->(a:ActionMeta)
                RETURN a.name AS name,
                       a.domain AS domain,
                       a.description AS description,
                       a.requiresApproval AS requiresApproval,
                       a.approvalRole AS approvalRole,
                       a.allowedRoles AS allowedRoles,
                       a.parametersJson AS parametersJson,
                       a.preconditions AS preconditions
                """;
        Collection<Map<String, Object>> rows = neo4jClient.query(cypher)
                .bind(domain).to("domain")
                .fetch()
                .all();

        List<OntologySchema.ActionSchema> actions = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            actions.add(OntologySchema.ActionSchema.builder()
                    .name(textValue(row.get("name")))
                    .domain(textValue(row.get("domain")))
                    .description(textValue(row.get("description")))
                    .requiresApproval(Boolean.TRUE.equals(row.get("requiresApproval")))
                    .approvalRole(textValue(row.get("approvalRole")))
                    .allowedRoles(toStringList(row.get("allowedRoles")))
                    .parameters(parseJsonMap(textValue(row.get("parametersJson"))))
                    .preconditions(toStringList(row.get("preconditions")))
                    .build());
        }
        return actions;
    }
    private String toNeo4jRelType(String linkName) {
        // 将 camelCase 的 dependsOnEquipment 转为 UPPER_SNAKE_CASE 的 DEPENDS_ON_EQUIPMENT
        return linkName.replaceAll("([a-z])([A-Z]+)", "$1_$2").toUpperCase();
    }
}
