package com.item.platform.ontology.service;

import com.item.platform.model.LogicalQuery;
import com.item.platform.model.LogicalQueryFactResult;
import com.item.platform.model.OntologySchema;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

@Slf4j
@Service
public class OntologyGraphQueryService {
    /**
     * 按边进行图搜索
     * @param linkDefMap
     * @param query
     * @param primaryBusinessObject
     * @param factSnapshot
     * @return
     */
    public LogicalQueryFactResult graphQuery(Map<String, OntologySchema.LinkSchema> linkDefMap, LogicalQuery query,
                                             LogicalQueryFactResult.AssembledBusinessObject primaryBusinessObject,
                                             LogicalQueryFactResult.FactSnapshot factSnapshot){
        int maxDepth = (query.maxDepth() != null && query.maxDepth() > 0) ? query.maxDepth() : 2;
        Set<String> includeLinks = (query.include() != null && !query.include().isEmpty())
                ? new HashSet<>(query.include())
                : null;
        Map<String, Map<String, LogicalQueryFactResult.AssembledBusinessObject>> activeFactStore = factSnapshot.factStore();
        List<LogicalQueryFactResult.AssembledLinkRelation> activeVerifiedLinks = factSnapshot.verifiedLinks();
        GraphExpansion initialExpansion = expandGraph(primaryBusinessObject, includeLinks, maxDepth, activeFactStore, activeVerifiedLinks);
        boolean includeLinkInstances = query.includeLinkInstances() == null || query.includeLinkInstances();
        if (!matchesFilter(linkDefMap,query.filter(), primaryBusinessObject, initialExpansion.relatedObjects(), initialExpansion.links())) {
            return null;
        }
        return new LogicalQueryFactResult(
                primaryBusinessObject,
                initialExpansion.relatedObjects(),
                includeLinkInstances ? initialExpansion.links() : List.of()
        );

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
    private GraphExpansion expandGraph(
            LogicalQueryFactResult.AssembledBusinessObject start,
            Set<String> firstHopLinks,
            int maxDepth,
            Map<String, Map<String, LogicalQueryFactResult.AssembledBusinessObject>> activeFactStore,
            List<LogicalQueryFactResult.AssembledLinkRelation> activeVerifiedLinks
    ) {
        //遍历到的关联业务对象
        List<LogicalQueryFactResult.AssembledBusinessObject> related = new ArrayList<>();
        //遍历到的关系边
        List<LogicalQueryFactResult.AssembledLinkRelation> edges = new ArrayList<>();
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

            for (LogicalQueryFactResult.AssembledLinkRelation edge : activeVerifiedLinks) {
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
                LogicalQueryFactResult.AssembledBusinessObject targetObj = activeFactStore.getOrDefault(edge.toObjectType(), Map.of()).get(edge.toCanonicalId());
                //如果目标对象存在，且之前没访问过，就加入 related
                if (targetObj != null && visited.add(targetObj.objectType() + ":" + targetObj.canonicalId())) {
                    related.add(targetObj);
                    //以 depth + 1 放进队列继续向外扩展
                    //这样可以避免环路，比如 A -> B -> A 这种情况无限循环。
                    queue.add(new NodeRef(targetObj.objectType(), targetObj.canonicalId(), current.depth() + 1));
                }
            }
        }

        return new GraphExpansion(related, edges);
    }

    /**
     * 按查询条件校验主对象及其已展开的关联对象是否命中。
     * @param filter 过滤器
     * @param primary 目标主对象
     * @param relatedObjects 扩展的对象
     * @param links  扩展的边
     * @return
     */
    private boolean matchesFilter(Map<String, OntologySchema.LinkSchema> linkDefMap ,
                                  LogicalQuery.FilterGroup filter,
                                  LogicalQueryFactResult.AssembledBusinessObject primary,
                                  List<LogicalQueryFactResult.AssembledBusinessObject> relatedObjects,
                                  List<LogicalQueryFactResult.AssembledLinkRelation> links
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
                .allMatch(cond -> {
                    OntologySchema.LinkSchema linkSchema = linkDefMap.get(cond.link());
                    return matchCondition(linkSchema,cond, primary, relatedObjects, links);
                });
        if (!andPassed) {
            return false;
        }
        // 只有 and 条件时，前面通过即可判定命中。
        if (orList.isEmpty()) {
            return true;
        }
        // and 条件全部通过后，or 条件至少命中一个才算最终匹配。
        return orList.stream()
                .anyMatch(cond -> {
                    OntologySchema.LinkSchema linkSchema = linkDefMap.get(cond.link());
                    return matchCondition(linkSchema,cond, primary, relatedObjects, links);
                });
    }

    /**
     * 校验单个过滤条件是否命中主对象或其直接关联对象的属性值。
     * @param cond 条件
     * @param primary 目标类型主对象
     * @param relatedObjects 遍历的扩展对象
     * @param links  遍历的扩展边
     * @return
     */
    private boolean matchCondition(OntologySchema.LinkSchema linkSchema,
                                   LogicalQuery.FilterCondition cond,
                                   LogicalQueryFactResult.AssembledBusinessObject primary,
                                   List<LogicalQueryFactResult.AssembledBusinessObject> relatedObjects,
                                   List<LogicalQueryFactResult.AssembledLinkRelation> links
    ) {
        Object actualValue;
        if (cond.link() == null || cond.link().isBlank()) {
            // 未指定 link 时，直接在主对象属性中取值。
            actualValue = primary.attributes().get(cond.property());
        } else {
            // 指定 link 时，先定位从主对象出发且关系名匹配的目标对象 id。
//            LinkSchema linkDef = linkDefMap.get(cond.link());
            if (linkSchema == null) {
                return false;
            }
            Set<String> targetIds = links.stream()
                    .filter(e -> cond.link().equals(e.linkName())
                            && primary.objectType().equals(e.fromObjectType())
                            && primary.canonicalId().equals(e.fromCanonicalId()))
                    .map(LogicalQueryFactResult.AssembledLinkRelation::toCanonicalId)
                    .collect(Collectors.toSet());

            // 再从已展开的关联对象中找到对应目标对象，并读取目标属性的第一个非空值。
            actualValue = relatedObjects.stream()
                    .filter(obj -> linkSchema.to().equals(obj.objectType()) && targetIds.contains(obj.canonicalId()))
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
    private record GraphExpansion(
            List<LogicalQueryFactResult.AssembledBusinessObject> relatedObjects,
            List<LogicalQueryFactResult.AssembledLinkRelation> links
    ) {}
}
