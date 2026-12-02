package com.example.ontology.manufacturing.service;

import com.example.ontology.dto.logical.LogicalQueryFactResult;
import com.example.ontology.dto.logical.LogicalQueryFactResult.*;
import com.example.ontology.dto.logical.LogicalQuery;
import static com.example.ontology.util.CollectionUtils.safeList;

import com.example.ontology.manufacturing.repository.BaseOntologyRepository;
import com.example.ontology.manufacturing.repository.MemoryOntologyRepository;
import com.example.ontology.model.OntologySchema;
import com.example.ontology.model.OntologySchema.*;
import com.example.ontology.request.UserRequest;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.*;
import java.util.stream.Collectors;



@Slf4j
@Service
public class OntologyQueryAssemblyService extends  Baseservice{
    @Autowired
    private MemoryOntologyRepository memoryOntologyRepository;
    @Autowired
    private OntologyQueryService ontologyQueryService;
    private OntologySchema ontologySchema;
    private Map<String, ObjectSchema> objectDefMap = Map.of();
    private Map<String, LinkSchema> linkDefMap = Map.of();

    // 统一事实库：objectType -> (canonicalId -> 业务对象实例)
    private Map<String, Map<String, LogicalQueryFactResult.AssembledBusinessObject>> factStore;
    // 已核验且当前有效的关系边
    private List<LogicalQueryFactResult.AssembledLinkRelation> verifiedLinks;

    @PostConstruct
    public void init() throws IOException {
        this.ontologySchema = memoryOntologyRepository.loadOntologySchema(DEFAULT_DOMAIN,List.of("PRODUCTION_SUPERVISOR"));
        BaseOntologyRepository.FactSnapshot factSnapshot = memoryOntologyRepository.loadFactSnapshot(ontologySchema);
        this.objectDefMap = safeList(ontologySchema.objects()).stream()
                .collect(Collectors.toMap(ObjectSchema::name, o -> o));
        this.linkDefMap = safeList(ontologySchema.links()).stream()
                .collect(Collectors.toMap(LinkSchema::name, l -> l));
        factStore = factSnapshot.factStore();
        verifiedLinks = factSnapshot.verifiedLinks();
    }

    /**
     * 第三步主入口：校验第二步逻辑查询请求 -> 解析关联与过滤 -> 组装主对象、关联对象与关系边
     */
    public List<LogicalQueryFactResult> validateAndAssemble(LogicalQuery query, UserRequest userRequest) {
        validateQueryRequest(query, userRequest.getPrincipal().getRoles().getFirst());
        List<String> userRoles = userRequest.getPrincipal() != null && userRequest.getPrincipal().getRoles() != null
                ? userRequest.getPrincipal().getRoles()
                : Collections.emptyList();
        BaseOntologyRepository.FactSnapshot factSnapshot = loadFactSnapshot(userRequest.getTaskContext().getDomain(),userRoles);
        Map<String, Map<String, AssembledBusinessObject>> activeFactStore = factSnapshot.factStore();
        List<AssembledLinkRelation> activeVerifiedLinks = factSnapshot.verifiedLinks();

        String objectType = query.objectType();
        Map<String, AssembledBusinessObject>  businessObjects= activeFactStore.getOrDefault(objectType, Map.of());

        Set<String> includeLinks = (query.include() != null && !query.include().isEmpty())
                ? new HashSet<>(query.include())
                : null;
        int maxDepth = (query.maxDepth() != null && query.maxDepth() > 0) ? query.maxDepth() : 2;
        boolean includeLinkInstances = query.includeLinkInstances() == null || query.includeLinkInstances();

        List<LogicalQueryFactResult> results = new ArrayList<>();
        //以指定类型的业务对象为起点通过边找相关的业务对象和边
        for (AssembledBusinessObject primary : businessObjects.values()) {
            TraversalBundle bundle = traverseAssociations(primary, includeLinks, maxDepth, activeFactStore, activeVerifiedLinks);

            if (!matchesFilter(query.filter(), primary, bundle.relatedObjects(), bundle.links())) {
                continue;
            }

            results.add(new LogicalQueryFactResult(
                    primary,
                    bundle.relatedObjects(),
                    includeLinkInstances ? bundle.links() : List.of()
            ));
        }

        return results;
    }

    /**
     * 1. 元模型与角色权限校验
     */
    private void validateQueryRequest(LogicalQuery query, String actorRole) {
        if (query == null || query.objectType() == null || query.objectType().isBlank()) {
            throw new IllegalArgumentException("逻辑查询缺少 objectType");
        }

        ObjectSchema rootObj = objectDefMap.get(query.objectType());
        if (rootObj == null) {
            throw new IllegalArgumentException("本体中未定义的对象类型: " + query.objectType());
        }
        if (!hasRoleAccess(rootObj.allowedRoles(), actorRole)) {
            throw new SecurityException("角色 [" + actorRole + "] 无权查询对象: " + rootObj.name());
        }

        List<LogicalQuery.FilterCondition> allConds = new ArrayList<>();
        if (query.filter() != null) {
            if (query.filter().and() != null) allConds.addAll(query.filter().and());
            if (query.filter().or() != null) allConds.addAll(query.filter().or());
        }

        for (LogicalQuery.FilterCondition cond : allConds) {
            if (!ALLOWED_OPERATORS.contains(cond.operator())) {
                throw new IllegalArgumentException("不支持的操作符: " + cond.operator());
            }

            ObjectSchema targetObj = rootObj;
            if (cond.link() != null && !cond.link().isBlank()) {
                LinkSchema linkDef = linkDefMap.get(cond.link());
                if (linkDef == null || !rootObj.name().equals(linkDef.from())) {
                    throw new IllegalArgumentException(
                            "对象 [" + rootObj.name() + "] 不存在有效出向 Link: " + cond.link()
                    );
                }
                targetObj = objectDefMap.get(linkDef.to());
            }
            String targetObjName = targetObj.name();
            PropertySchema propDef = targetObj.properties().stream()
                    .filter(p -> p.name().equals(cond.property()))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException(
                            "对象 [" + targetObjName + "] 不存在属性: " + cond.property()
                    ));

            if (!hasRoleAccess(propDef.allowedRoles(), actorRole)) {
                throw new SecurityException(
                        "角色 [" + actorRole + "] 无权访问属性: " + targetObj.name() + "." + propDef.name()
                );
            }

            if ("ENUM".equals(propDef.type()) && propDef.values() != null && cond.value() instanceof String strVal) {
                if (!propDef.values().contains(strVal)) {
                    throw new IllegalArgumentException(
                            "属性 [" + targetObj.name() + "." + propDef.name() + "] 的枚举值非法: " + strVal
                    );
                }
            }
        }

        if (query.include() != null) {
            for (String incLink : query.include()) {
                LinkSchema linkDef = linkDefMap.get(incLink);
                if (linkDef == null || !rootObj.name().equals(linkDef.from())) {
                    throw new IllegalArgumentException(
                            "include 中包含对象 [" + rootObj.name() + "] 不支持的 Link: " + incLink
                    );
                }
            }
        }
    }

    /**
     * 2. 沿已验证的 linkInstances 展开关联业务对象与关系边 <br>
     * 从一个主对象出发，沿着“已核验且有效”的关系边，按广度优先遍历把关联对象和关联边收集出来，最后打包成 TraversalBundle 返回
     * @param start 开始节点
     * @param firstHopLinks
     * @param maxDepth  搜索深度
     * @param activeFactStore 有效的对象集合
     * @param activeVerifiedLinks 有效的边
     * @return
     */
    private TraversalBundle traverseAssociations(
            AssembledBusinessObject start,
            Set<String> firstHopLinks,
            int maxDepth,
            Map<String, Map<String, AssembledBusinessObject>> activeFactStore,
            List<AssembledLinkRelation> activeVerifiedLinks
    ) {
        //遍历到的关联业务对象
        List<AssembledBusinessObject> related = new ArrayList<>();
        //遍历到的关系边
        List<AssembledLinkRelation> edges = new ArrayList<>();
        /**
         * 去重，避免循环关系导致重复遍历
         * 并先把起点对象 start 放进 visited。
         */
        Set<String> visited = new HashSet<>();
        visited.add(start.objectType() + ":" + start.canonicalId());

        record NodeRef(String type, String id, int depth) {}
        Queue<NodeRef> queue = new ArrayDeque<>();
        queue.add(new NodeRef(start.objectType(), start.canonicalId(), 0));

        while (!queue.isEmpty()) {
            // 以当前节点为起点的关系扩展
            NodeRef current = queue.poll();
            //每次从队列取一个节点，如果当前深度已经达到 maxDepth，就不再继续向外扩展。
            if (current.depth() >= maxDepth) {
                continue;
            }

            for (AssembledLinkRelation edge : activeVerifiedLinks) {
                // 类型或业务主键与当前节点不匹配时直接跳过。只走“出边”，不会反向走。
                if (!current.type().equals(edge.fromObjectType())
                        || !current.id().equals(edge.fromCanonicalId())) {
                    continue;
                }
                // 如果首层遍历，且配置了首跳关系限制，当前边不在允许集合内，需要被过滤
                // 是让查询里的 include 只限制“主对象的直接关联”，后续更深层的扩展不再受这个集合限制。
                if (current.depth() == 0 && firstHopLinks != null && !firstHopLinks.contains(edge.linkName())) {
                    continue;
                }

                edges.add(edge);
                //找到下一个目标对象
                AssembledBusinessObject targetObj = activeFactStore.getOrDefault(edge.toObjectType(), Map.of()).get(edge.toCanonicalId());
                //如果目标对象存在，且之前没访问过，就加入 related
                if (targetObj != null && visited.add(targetObj.objectType() + ":" + targetObj.canonicalId())) {
                    related.add(targetObj);
                    //以 depth + 1 放进队列继续向外扩展
                    //这样可以避免环路，比如 A -> B -> A 这种情况无限循环。
                    queue.add(new NodeRef(targetObj.objectType(), targetObj.canonicalId(), current.depth() + 1));
                }
            }
        }

        return new TraversalBundle(related, edges);
    }

    /**
     * 按查询条件校验主对象及其已展开的关联对象是否命中。
     * @param filter 过滤器
     * @param primary 目标主对象
     * @param relatedObjects 扩展的对象
     * @param links  扩展的边
     * @return
     */
    private boolean matchesFilter(
            LogicalQuery.FilterGroup filter,
            AssembledBusinessObject primary,
            List<AssembledBusinessObject> relatedObjects,
            List<AssembledLinkRelation> links
    ) {
        // 未传过滤条件时，默认当前主对象命中。
        if (filter == null) {
            return true;
        }
        List<LogicalQuery.FilterCondition> andList =
                filter.and() != null ? filter.and() : List.of();
        List<LogicalQuery.FilterCondition> orList =
                filter.or() != null ? filter.or() : List.of();

        // and 条件需要全部满足，只要有一个失败就可以直接返回 false。
        boolean andPassed = andList.stream()
                .allMatch(cond -> matchCondition(cond, primary, relatedObjects, links));
        if (!andPassed) {
            return false;
        }
        // 只有 and 条件时，前面通过即可判定命中。
        if (orList.isEmpty()) {
            return true;
        }
        // and 条件全部通过后，or 条件至少命中一个才算最终匹配。
        return orList.stream()
                .anyMatch(cond -> matchCondition(cond, primary, relatedObjects, links));
    }

    /**
     * 校验单个过滤条件是否命中主对象或其直接关联对象的属性值。
     * @param cond 条件
     * @param primary 目标类型主对象
     * @param relatedObjects 遍历的扩展对象
     * @param links  遍历的扩展边
     * @return
     */
    private boolean matchCondition(
            LogicalQuery.FilterCondition cond,
            AssembledBusinessObject primary,
            List<AssembledBusinessObject> relatedObjects,
            List<AssembledLinkRelation> links
    ) {
        Object actualValue;
        if (cond.link() == null || cond.link().isBlank()) {
            // 未指定 link 时，直接在主对象属性中取值。
            actualValue = primary.attributes().get(cond.property());
        } else {
            // 指定 link 时，先定位从主对象出发且关系名匹配的目标对象 id。
            LinkSchema linkDef = linkDefMap.get(cond.link());
            if (linkDef == null) {
                return false;
            }
            Set<String> targetIds = links.stream()
                    .filter(e -> cond.link().equals(e.linkName())
                            && primary.objectType().equals(e.fromObjectType())
                            && primary.canonicalId().equals(e.fromCanonicalId()))
                    .map(AssembledLinkRelation::toCanonicalId)
                    .collect(Collectors.toSet());

            // 再从已展开的关联对象中找到对应目标对象，并读取目标属性的第一个非空值。
            actualValue = relatedObjects.stream()
                    .filter(obj -> linkDef.to().equals(obj.objectType()) && targetIds.contains(obj.canonicalId()))
                    .map(obj -> obj.attributes().get(cond.property()))
                    .filter(Objects::nonNull)
                    .findFirst()
                    .orElse(null);
        }

        // 按操作符执行最终比较。当前实现支持 eq、neq、in。
        return switch (cond.operator()) {
            case "eq" -> Objects.equals(actualValue, cond.value());
            case "neq" -> !Objects.equals(actualValue, cond.value());
            case "in" -> cond.value() instanceof Collection<?> col && col.contains(actualValue);
            default -> throw new IllegalArgumentException("不支持的操作符: " + cond.operator());
        };
    }





    /**
     * 优先从 Neo4j 读取当前对象及关系的事实快照，若数据库暂不可用则回退到启动时加载的 JSON 示例数据。
     */
    private BaseOntologyRepository.FactSnapshot loadFactSnapshot(String domain,List<String> roles) {
        ontologySchema = ontologyQueryService.queryAvailableDefinitions(domain,roles);
        return ontologyQueryService.loadFactSnapshotFromNeo4j(ontologySchema);
//        try {
//            return loadFactSnapshotFromNeo4j();
//        } catch (Exception e) {
//            log.warn("从 Neo4j 加载事实失败，回退到本地 JSON 示例数据", e);
//            return new FactSnapshot(copyFactStore(factStore), List.copyOf(verifiedLinks));
//        }
    }
    private Map<String, Map<String, AssembledBusinessObject>> copyFactStore(
            Map<String, Map<String, AssembledBusinessObject>> source
    ) {
        Map<String, Map<String, AssembledBusinessObject>> copied = new LinkedHashMap<>();
        source.forEach((objectType, objects) -> copied.put(objectType, new LinkedHashMap<>(objects)));
        return copied;
    }


    private record TraversalBundle(
            List<AssembledBusinessObject> relatedObjects,
            List<AssembledLinkRelation> links
    ) {}


}
