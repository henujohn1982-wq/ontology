package com.item.platform.ontology.repository;

import com.item.platform.model.OntologySchema;
import com.item.platform.model.OntologySchema.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.stereotype.Repository;

import java.util.*;
import java.util.stream.Collectors;

import static com.item.platform.util.CollectionUtils.*;
import static com.item.platform.util.StringUtils.*;

/**
 * Neo4jOntology查询服务
 */
@Slf4j
@Repository
@RequiredArgsConstructor
public class Neo4jOntologySchemaRepository extends BaseOntologyRepository {
    @Autowired
    private  Neo4jClient neo4jClient;

    /**
     * 从 Neo4j 查询当前请求可用的本体定义，并按角色过滤受限元数据。
     */
    public OntologySchema queryAvailableDefinitions(String domain,List<String> roles) {
        // 0. 查询本体版本
        String version = queryOntologyVersion(domain).orElse("unknown");

        // 1. 查询当前域下用户有权访问的 ObjectMeta 及其 PropertyMeta
        List<ObjectSchema> objects = queryAllowedObjectsAndProperties(domain, roles);
        Set<String> visibleObjectNames = objects.stream()
                .map(ObjectSchema::name)
                .collect(Collectors.toSet());

        // 2. 查询 LinkMeta，仅保留两端 Object 均在可见集合内的关系（防止越权暴露对象关系）
        List<LinkSchema> links = queryLinksInDomain(domain).stream()
                .filter(link -> visibleObjectNames.contains(link.from()) && visibleObjectNames.contains(link.to()))
                .collect(Collectors.toList());

        // 3. 查询当前业务域生效的 RuleMeta
        List<RuleSchema> rules = queryRulesInDomain(domain);

        // 4. 查询当前用户有权发起的 ActionMeta
        List<ActionSchema> actions = queryAllowedActionsInDomain(domain, roles);

        return OntologySchema.builder()
                .domain(domain)
                .ontologyVersion(version)
                .objects(objects)
                .links(links)
                .rules(rules)
                .actions(actions)
                .build();
    }
    private List<ObjectSchema> queryAllowedObjectsAndProperties(String domain, List<String> roles) {
        String cypher = """
                MATCH (d:DomainMeta {code: $domain})-[:HAS_OBJECT]->(o:ObjectMeta)
                WHERE ANY(r IN $roles WHERE r IN o.allowedRoles) OR '*' IN o.allowedRoles
                OPTIONAL MATCH (o)-[:HAS_PROPERTY]->(p:PropertyMeta)
                WHERE p IS NULL
                   OR ANY(r IN $roles WHERE r IN p.allowedRoles)
                   OR '*' IN p.allowedRoles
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
                           values: p.values,
                           allowedRoles: p.allowedRoles
                         } ELSE null END
                       ) AS props
                """;

        Collection<Map<String, Object>> rows = neo4jClient.query(cypher)
                .bind(domain).to("domain")
                .bind(roles).to("roles")
                .fetch()
                .all();

        List<ObjectSchema> result = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            List<PropertySchema> propSchemas = new ArrayList<>();
            Object rawProps = row.get("props");
            if (rawProps instanceof List<?> rawList) {
                for (Object item : rawList) {
                    if (item instanceof Map<?, ?> propMap && propMap.get("name") != null) {
                        propSchemas.add(PropertySchema.builder()
                                .name(String.valueOf(propMap.get("name")))
                                .type(toStringOrNull(propMap.get("type")))
                                .source(toStringOrNull(propMap.get("source")))
                                .description(toStringOrNull(propMap.get("description")))
                                .values(toStringList(propMap.get("values")))
                                .allowedRoles(toStringList(propMap.get("allowedRoles")))
                                .build());
                    }
                }
            }

            result.add(ObjectSchema.builder()
                    .name(String.valueOf(row.get("objName")))
                    .domain(toStringOrNull(row.get("objDomain")))
                    .description(toStringOrNull(row.get("objDesc")))
                    .primaryKey(toStringOrNull(row.get("primaryKey")))
                    .properties(propSchemas)
                    .allowedRoles(toStringList(row.get("allowedRoles")))
                    .build());
        }
        return result;
    }
//    /**
//     * 重载方法：按业务域从 Neo4j 加载本体定义。
//     */
//    public  OntologySchema loadOntologySchema(String domain) {
//        OntologySchema dbOntology = OntologySchema.builder()
//                .ontologyVersion(queryOntologyVersion(domain).orElse("unknown"))
//                .domain(domain)
//                .objects(queryObjectsFromNeo4j(domain))
//                .links(queryLinksFromNeo4j(domain))
//                .rules(queryRulesFromNeo4j(domain))
//                .actions(queryActionsFromNeo4j(domain))
//                .build();
//        return dbOntology;
//    }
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
//    private List<ObjectSchema> queryObjectsFromNeo4j(String domain) {
//        String cypher = """
//                MATCH (:DomainMeta {code: $domain})-[:HAS_OBJECT]->(o:ObjectMeta)
//                OPTIONAL MATCH (o)-[:HAS_PROPERTY]->(p:PropertyMeta)
//                RETURN o.name AS objName,
//                       o.domain AS objDomain,
//                       o.description AS objDesc,
//                       o.primaryKey AS primaryKey,
//                       o.allowedRoles AS allowedRoles,
//                       collect(
//                         CASE WHEN p IS NOT NULL THEN {
//                           name: p.name,
//                           type: p.type,
//                           source: p.source,
//                           description: p.description,
//                           category: p.category,
//                           values: p.values,
//                           allowedRoles: p.allowedRoles
//                         } ELSE null END
//                       ) AS props
//                """;
//        Collection<Map<String, Object>> rows = neo4jClient.query(cypher)
//                .bind(domain).to("domain")
//                .fetch()
//                .all();
//
//        List<ObjectSchema> objects = new ArrayList<>();
//        for (Map<String, Object> row : rows) {
//            objects.add(ObjectSchema.builder()
//                    .name(textValue(row.get("objName")))
//                    .domain(textValue(row.get("objDomain")))
//                    .description(textValue(row.get("objDesc")))
//                    .primaryKey(textValue(row.get("primaryKey")))
//                    .allowedRoles(CollectionUtils.toStringList(row.get("allowedRoles")))
//                    .properties(toPropertySchemas(row.get("props")))
//                    .build());
//        }
//        return objects;
//    }
//    private List<PropertySchema> toPropertySchemas(Object rawProps) {
//        if (!(rawProps instanceof List<?> rawList)) {
//            return List.of();
//        }
//        List<PropertySchema> properties = new ArrayList<>();
//        for (Object item : rawList) {
//            if (!(item instanceof Map<?, ?> propMap) || propMap.get("name") == null) {
//                continue;
//            }
//            properties.add(PropertySchema.builder()
//                    .name(textValue(propMap.get("name")))
//                    .type(textValue(propMap.get("type")))
//                    .source(textValue(propMap.get("source")))
//                    .description(textValue(propMap.get("description")))
//                    .category(textValue(propMap.get("category")))
//                    .values(toStringList(propMap.get("values")))
//                    .allowedRoles(toStringList(propMap.get("allowedRoles")))
//                    .build());
//        }
//        return properties;
//    }
//    private List<LinkSchema> queryLinksFromNeo4j(String domain) {
//        String cypher = """
//                MATCH (:DomainMeta {code: $domain})-[:HAS_LINK]->(l:LinkMeta)
//                OPTIONAL MATCH (l)-[:FROM_OBJECT]->(fromObj:ObjectMeta)
//                OPTIONAL MATCH (l)-[:TO_OBJECT]->(toObj:ObjectMeta)
//                RETURN l.name AS name,
//                       l.domain AS domain,
//                       fromObj.name AS fromObjName,
//                       toObj.name AS toObjName,
//                       l.cardinality AS cardinality,
//                       l.description AS description
//                """;
//        return new ArrayList<>(neo4jClient.query(cypher)
//                .bind(domain).to("domain")
//                .fetchAs(LinkSchema.class)
//                .mappedBy((typeSystem, record) -> LinkSchema.builder()
//                        .name(record.get("name").asString(null))
//                        .domain(record.get("domain").asString(null))
//                        .from(record.get("fromObjName").asString(null))
//                        .to(record.get("toObjName").asString(null))
//                        .cardinality(record.get("cardinality").asString(null))
//                        .description(record.get("description").asString(null))
//                        .build())
//                .all());
//    }
//    private List<RuleSchema> queryRulesFromNeo4j(String domain) {
//        String cypher = """
//                MATCH (:DomainMeta {code: $domain})-[:HAS_RULE]->(r:RuleMeta)
//                RETURN r.ruleId AS ruleId,
//                       r.domain AS domain,
//                       r.version AS version,
//                       r.description AS description
//                """;
//        return new ArrayList<>(neo4jClient.query(cypher)
//                .bind(domain).to("domain")
//                .fetchAs(RuleSchema.class)
//                .mappedBy((typeSystem, record) -> RuleSchema.builder()
//                        .ruleId(record.get("ruleId").asString(null))
//                        .domain(record.get("domain").asString(null))
//                        .version(record.get("version").asString(null))
//                        .description(record.get("description").asString(null))
//                        .build())
//                .all());
//    }
//
//    private List<ActionSchema> queryActionsFromNeo4j(String domain) {
//        String cypher = """
//                MATCH (:DomainMeta {code: $domain})-[:HAS_ACTION]->(a:ActionMeta)
//                RETURN a.name AS name,
//                       a.domain AS domain,
//                       a.description AS description,
//                       a.requiresApproval AS requiresApproval,
//                       a.approvalRole AS approvalRole,
//                       a.allowedRoles AS allowedRoles,
//                       a.parametersJson AS parametersJson,
//                       a.preconditions AS preconditions
//                """;
//        Collection<Map<String, Object>> rows = neo4jClient.query(cypher)
//                .bind(domain).to("domain")
//                .fetch()
//                .all();
//
//        List<ActionSchema> actions = new ArrayList<>();
//        for (Map<String, Object> row : rows) {
//            actions.add(ActionSchema.builder()
//                    .name(textValue(row.get("name")))
//                    .domain(textValue(row.get("domain")))
//                    .description(textValue(row.get("description")))
//                    .requiresApproval(Boolean.TRUE.equals(row.get("requiresApproval")))
//                    .approvalRole(textValue(row.get("approvalRole")))
//                    .allowedRoles(toStringList(row.get("allowedRoles")))
//                    .parameters(parseJsonMap(textValue(row.get("parametersJson"))))
//                    .preconditions(toStringList(row.get("preconditions")))
//                    .build());
//        }
//        return actions;
//    }
    private List<LinkSchema> queryLinksInDomain(String domain) {
        String cypher = """
                MATCH (d:DomainMeta {code: $domain})-[:HAS_LINK]->(l:LinkMeta)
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
                .fetchAs(LinkSchema.class)
                .mappedBy((typeSystem, record) -> LinkSchema.builder()
                        .name(record.get("name").asString(null))
                        .domain(record.get("domain").asString(null))
                        .from(record.get("fromObjName").asString(null))
                        .to(record.get("toObjName").asString(null))
                        .cardinality(record.get("cardinality").asString(null))
                        .description(record.get("description").asString(null))
                        .build())
                .all());
    }

    private List<RuleSchema> queryRulesInDomain(String domain) {
        String cypher = """
                MATCH (d:DomainMeta {code: $domain})-[:HAS_RULE]->(r:RuleMeta)
                RETURN r.ruleId AS ruleId,
                       r.domain AS domain,
                       r.version AS version,
                       r.description AS description
                """;

        return new ArrayList<>(neo4jClient.query(cypher)
                .bind(domain).to("domain")
                .fetchAs(RuleSchema.class)
                .mappedBy((typeSystem, record) -> RuleSchema.builder()
                        .ruleId(record.get("ruleId").asString(null))
                        .domain(record.get("domain").asString(null))
                        .version(record.get("version").asString(null))
                        .description(record.get("description").asString(null))
                        .build())
                .all());
    }

    private List<ActionSchema> queryAllowedActionsInDomain(String domain, List<String> roles) {
        String cypher = """
                MATCH (d:DomainMeta {code: $domain})-[:HAS_ACTION]->(a:ActionMeta)
                WHERE ANY(r IN $roles WHERE r IN a.allowedRoles) OR '*' IN a.allowedRoles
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
                .bind(roles).to("roles")
                .fetch()
                .all();

        List<ActionSchema> actions = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> paramsMap = parseJsonMap(toStringOrNull(row.get("parametersJson")));
            List<ActionParameterSchema> parameters = toActionParameterSchemas(paramsMap);
            List<PreconditionSchema> preconditions = toPreconditionSchemas(row.get("preconditions"));
            boolean requiresApproval = Boolean.TRUE.equals(row.get("requiresApproval"));

            actions.add(ActionSchema.builder()
                    .name(String.valueOf(row.get("name")))
                    .domain(toStringOrNull(row.get("domain")))
                    .description(toStringOrNull(row.get("description")))
                    .requiresApproval(requiresApproval)
                    .approvalRole(toStringOrNull(row.get("approvalRole")))
                    .allowedRoles(toStringList(row.get("allowedRoles")))
                    .parameters(parameters)
                    .preconditions(preconditions)
                    .build());
        }
        return actions;
    }

    /** 将参数定义 Map 转换为 ActionParameterSchema 列表。 */
    private List<ActionParameterSchema> toActionParameterSchemas(Map<String, Object> paramsMap) {
        if (paramsMap == null || paramsMap.isEmpty()) {
            return List.of();
        }

        List<ActionParameterSchema> parameters = new ArrayList<>();
        for (Map.Entry<String, Object> entry : paramsMap.entrySet()) {
            if (entry.getKey() == null || entry.getKey().isBlank()) {
                continue;
            }

            Map<String, Object> parameterSpec = toMutableMap(entry.getValue());
            if (parameterSpec.isEmpty()) {
                log.warn("忽略无效的 Action 参数定义, name={}, value={}", entry.getKey(), entry.getValue());
                continue;
            }

            parameters.add(new ActionParameterSchema(
                    entry.getKey(),
                    toStringOrNull(parameterSpec.get("type")),
                    toBooleanOrNull(parameterSpec.get("required")),
                    toStringList(parameterSpec.get("enum")),
                    toObjectList(parameterSpec.get("allowedValues")),
                    parameterSpec.get("defaultValue"),
                    toStringOrNull(parameterSpec.get("fromBasisPath"))
            ));
        }
        return parameters;
    }

    /** 将 Neo4j 中的前置条件定义转换为 PreconditionSchema 列表。 */
    private List<PreconditionSchema> toPreconditionSchemas(Object rawPreconditions) {
        if (!(rawPreconditions instanceof List<?> rawList) || rawList.isEmpty()) {
            return List.of();
        }

        List<PreconditionSchema> preconditions = new ArrayList<>();
        for (Object item : rawList) {
            if (item instanceof Map<?, ?> rawMap) {
                Map<String, Object> preconditionMap = new LinkedHashMap<>();
                rawMap.forEach((key, value) -> preconditionMap.put(String.valueOf(key), value));
                preconditions.add(new PreconditionSchema(
                        toStringOrNull(preconditionMap.get("code")),
                        toStringOrNull(preconditionMap.get("expression")),
                        toStringOrNull(preconditionMap.get("errorMessage")),
                        toBooleanOrNull(preconditionMap.get("blocking"))
                ));
                continue;
            }

            String expression = toStringOrNull(item);
            if (expression != null && !expression.isBlank()) {
                preconditions.add(new PreconditionSchema(null, expression, null, true));
            }
        }
        return preconditions;
    }

    /** 安全读取布尔值，无法识别时返回 null。 */
    private Boolean toBooleanOrNull(Object value) {
        if (value instanceof Boolean booleanValue) {
            return booleanValue;
        }
        if (value instanceof String text && !text.isBlank()) {
            return Boolean.parseBoolean(text);
        }
        return null;
    }

    /** 将任意 List 值转换为对象列表，保留原始元素类型。 */
    private List<Object> toObjectList(Object value) {
        if (value instanceof List<?> rawList) {
            return new ArrayList<>(rawList);
        }
        return List.of();
    }
}
