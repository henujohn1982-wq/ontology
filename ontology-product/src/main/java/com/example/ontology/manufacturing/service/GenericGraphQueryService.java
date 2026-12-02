package com.example.ontology.manufacturing.service;

import com.example.ontology.dto.logical.LogicalQuery;
import com.example.ontology.dto.logical.LogicalQuery.*;
import com.example.ontology.dto.logical.QntologyQueryResult.*;
import com.example.ontology.model.OntologySchema.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import lombok.Getter;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.util.*;

@Service
@Getter
public class GenericGraphQueryService {
    private final ObjectMapper objectMapper = new ObjectMapper();
    private OntologyService ontologyRepository;
    // 统一索引：objectType -> (canonicalId -> 实例属性 Map)
    private final Map<String, Map<String, Map<String, Object>>> instanceStore = new HashMap<>();
    private final List<RelatedLinkEdge> linkEdges = new ArrayList<>();

    @PostConstruct
    @SuppressWarnings("unchecked")
    public void loadFactsGraph() throws IOException {
        try (InputStream in = new ClassPathResource("ontology/facts-manufacturing.json").getInputStream()) {
            JsonNode root = objectMapper.readTree(in);

            indexArray(root, "productionOrders", "ProductionOrder", "orderId");
            indexArray(root, "equipments", "Equipment", "equipmentId");
            indexArray(root, "lines", "ProductionLine", "lineId");
            indexArray(root, "engineers", "MaintenanceEngineer", "engineerId");
            indexArray(root, "workOrders", "MaintenanceWorkOrder", "workOrderId");

            if (root.has("linkInstances") && root.get("linkInstances").isArray()) {
                for (JsonNode edgeNode : root.get("linkInstances")) {
                    boolean isVerified = edgeNode.path("isVerified").asBoolean(false);
                    boolean effective = edgeNode.path("effectiveTo").isNull() || edgeNode.path("effectiveTo").asText().isBlank();
                    if (isVerified && effective) {
                        linkEdges.add(new RelatedLinkEdge(
                                edgeNode.path("linkName").asText(),
                                edgeNode.path("fromObjectType").asText(),
                                edgeNode.path("fromCanonicalId").asText(),
                                edgeNode.path("toObjectType").asText(),
                                edgeNode.path("toCanonicalId").asText(),
                                isVerified,
                                edgeNode.path("sourceSystem").asText("UNKNOWN")
                        ));
                    }
                }
            }
        }
    }

    public List<GenericQueryItemResult> execute(LogicalQuery request) {
        String rootType = request.objectType();
        ObjectSchema rootObjDef = ontologyRepository.findObject(rootType)
                .orElseThrow(() -> new IllegalArgumentException("未知对象类型: " + rootType));

        String pkName = rootObjDef.primaryKey();
        Map<String, Map<String, Object>> candidates = instanceStore.getOrDefault(rootType, Map.of());

        int maxDepth = (request.maxDepth() != null && request.maxDepth() > 0) ? request.maxDepth() : 2;
        Set<String> allowedStartLinks = (request.include() != null && !request.include().isEmpty())
                ? new HashSet<>(request.include())
                : null;
        boolean includeEdges = request.includeLinkInstances() == null || request.includeLinkInstances();

        List<GenericQueryItemResult> results = new ArrayList<>();

        for (Map<String, Object> rootAttrs : candidates.values()) {
            String rootId = String.valueOf(rootAttrs.get(pkName));

            // 先展开一层用于过滤条件匹配（若 filter 中包含 link 条件）
            GraphExpansion initialExpansion = expandGraph(rootType, rootId, allowedStartLinks, maxDepth);

            if (!matchesFilter(request.filter(), rootAttrs, initialExpansion.relatedInstances())) {
                continue;
            }

            List<RelatedLinkEdge> outEdges = includeEdges ? initialExpansion.edges() : List.of();
            results.add(new GenericQueryItemResult(
                    rootType,
                    rootId,
                    rootAttrs,
                    initialExpansion.relatedInstances(),
                    outEdges
            ));
        }

        return results;
    }

    /**
     * 通用多跳图遍历：按 ontology links 元模型与 linkInstances 边表动态展开关联实例和关系
     */
    private GraphExpansion expandGraph(
            String startType,
            String startId,
            Set<String> firstHopLinkFilter,
            int maxDepth
    ) {
        List<RelatedInstanceNode> collectedInstances = new ArrayList<>();
        List<RelatedLinkEdge> collectedEdges = new ArrayList<>();
        Set<String> visitedInstances = new HashSet<>();
        visitedInstances.add(startType + ":" + startId);

        record Frontier(String objectType, String canonicalId, int depth) {}
        Queue<Frontier> queue = new ArrayDeque<>();
        queue.add(new Frontier(startType, startId, 0));

        while (!queue.isEmpty()) {
            Frontier current = queue.poll();
            if (current.depth() >= maxDepth) {
                continue;
            }

            // 查本体中该对象允许的出向 Link
            Set<String> validLinkNames = ontologyRepository.getOutgoingLinks(current.objectType())
                    .stream()
                    .map(LinkSchema::name)
                    .collect(java.util.stream.Collectors.toSet());

            for (RelatedLinkEdge edge : linkEdges) {
                if (!current.objectType().equals(edge.fromObjectType())
                        || !current.canonicalId().equals(edge.fromCanonicalId())
                        || !validLinkNames.contains(edge.linkName())) {
                    continue;
                }

                // 第 1 跳若指定了 include 过滤，则按 include 筛选；后续跳数按本体关系继续展开
                if (current.depth() == 0 && firstHopLinkFilter != null && !firstHopLinkFilter.contains(edge.linkName())) {
                    continue;
                }

                collectedEdges.add(edge);

                String targetKey = edge.toObjectType() + ":" + edge.toCanonicalId();
                Map<String, Object> targetAttrs = instanceStore
                        .getOrDefault(edge.toObjectType(), Map.of())
                        .get(edge.toCanonicalId());

                if (targetAttrs != null && visitedInstances.add(targetKey)) {
                    int nextDepth = current.depth() + 1;
                    collectedInstances.add(new RelatedInstanceNode(
                            edge.toObjectType(),
                            edge.toCanonicalId(),
                            nextDepth,
                            targetAttrs
                    ));
                    queue.add(new Frontier(edge.toObjectType(), edge.toCanonicalId(), nextDepth));
                }
            }
        }

        return new GraphExpansion(collectedInstances, collectedEdges);
    }

    private boolean matchesFilter(
            FilterGroup filter,
            Map<String, Object> rootAttrs,
            List<RelatedInstanceNode> relatedInstances
    ) {
        if (filter == null) {
            return true;
        }
        List<LogicalQuery.FilterCondition> andList =
                filter.and() != null ? filter.and() : List.of();
        List<LogicalQuery.FilterCondition> orList =
                filter.or() != null ? filter.or() : List.of();

        boolean andOk = andList.stream().allMatch(c -> matchSingle(c, rootAttrs, relatedInstances));
        if (!andOk) {
            return false;
        }
        if (orList.isEmpty()) {
            return true;
        }
        return orList.stream().anyMatch(c -> matchSingle(c, rootAttrs, relatedInstances));
    }

    private boolean matchSingle(
            LogicalQuery.FilterCondition cond,
            Map<String, Object> rootAttrs,
            List<RelatedInstanceNode> relatedInstances
    ) {
        Object actual;
        if (cond.link() == null || cond.link().isBlank()) {
            actual = rootAttrs.get(cond.property());
        } else {
            // 按 linkName 找到对应的目标对象类型，再从关联实例中取值
            Optional<LinkSchema> linkDef = ontologyRepository.findLink(cond.link());
            if (linkDef.isEmpty()) {
                return false;
            }
            actual = relatedInstances.stream()
                    .filter(node -> linkDef.get().to().equals(node.objectType()))
                    .map(node -> node.attributes().get(cond.property()))
                    .filter(Objects::nonNull)
                    .findFirst()
                    .orElse(null);
        }

        return switch (cond.operator()) {
            case "eq" -> Objects.equals(actual, cond.value());
            case "neq" -> !Objects.equals(actual, cond.value());
            case "in" -> cond.value() instanceof Collection<?> col && col.contains(actual);
            default -> throw new IllegalArgumentException("不支持的操作符: " + cond.operator());
        };
    }

    @SuppressWarnings("unchecked")
    private void indexArray(JsonNode root, String arrayField, String objectType, String pkField) {
        Map<String, Map<String, Object>> map = new LinkedHashMap<>();
        if (root.has(arrayField) && root.get(arrayField).isArray()) {
            for (JsonNode item : root.get(arrayField)) {
                Map<String, Object> attrs = objectMapper.convertValue(item, Map.class);
                Object pkVal = attrs.get(pkField);
                if (pkVal != null) {
                    map.put(String.valueOf(pkVal), attrs);
                }
            }
        }
        instanceStore.put(objectType, map);
    }

    private record GraphExpansion(
            List<RelatedInstanceNode> relatedInstances,
            List<RelatedLinkEdge> edges
    ) {}
}
