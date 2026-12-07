package com.item.platform.ontology.service;

import com.item.platform.model.LogicalQueryFactResult.*;
import com.item.platform.model.LogicalQueryFactResult;
import com.item.platform.model.OntologySchema;
import com.item.platform.model.OntologySchema.*;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Component
public class GenericRuleMatcher {

    private static final Pattern PRIMARY_ATTR_PATTERN = Pattern.compile("\\bprimary\\.([a-zA-Z0-9_]+)");
    private static final Pattern RELATED_ATTR_PATTERN = Pattern.compile("\\brelated\\.([a-zA-Z0-9_]+)\\.([a-zA-Z0-9_]+)");

    /**
     * 通用匹配规约：完全由 RuleSchema 元数据驱动，必要时从 conditionExpression 与本体元模型自动补充推断，不含任何规则名硬编码
     */
    public record RuleMatchingSpec(
            String ruleId,
            String domain,
            String version,
            boolean enabled,
            int priority,
            Set<String> targetObjectTypes,
            Set<String> requiredLinks,
            Set<String> requiredRelatedObjectTypes,
            Set<String> requiredPrimaryAttributes,
            Map<String, Set<String>> requiredRelatedAttributes,
            String derivedProperty,
            boolean requireVerifiedLink
    ) {
        public static RuleMatchingSpec fromRuleDef(
                RuleSchema rule,
                String fallbackDomain,
                Collection<ObjectSchema> objectDefs,
                Collection<LinkSchema> linkDefs
        ) {
            String resolvedDomain = (rule.domain() != null && !rule.domain().isBlank())
                    ? rule.domain()
                    : fallbackDomain;

            // 从 conditionExpression 通用提取 primary.<prop> 与 related.<ObjectType>.<prop>
            Set<String> inferredPrimaryAttrs = new LinkedHashSet<>();
            Map<String, Set<String>> inferredRelatedAttrs = new LinkedHashMap<>();
            Set<String> inferredRelatedTypes = new LinkedHashSet<>();
            extractFromExpression(rule.conditionExpression(), inferredPrimaryAttrs, inferredRelatedAttrs, inferredRelatedTypes);

            // 若表达式引用了关联对象类型但未显式声明 requiredLinks，可结合本体 LinkDef 自动推断可达关系（可选辅助）
            Set<String> inferredLinks = inferLinksFromRelatedTypes(inferredRelatedTypes, objectDefs, linkDefs);

            Set<String> targets = new LinkedHashSet<>(rule.targetObjectTypesOrDefault());

            Set<String> links = rule.requiredLinksOrDefault().isEmpty()
                    ? inferredLinks
                    : new LinkedHashSet<>(rule.requiredLinksOrDefault());

            Set<String> relTypes = rule.requiredRelatedObjectTypesOrDefault().isEmpty()
                    ? inferredRelatedTypes
                    : new LinkedHashSet<>(rule.requiredRelatedObjectTypesOrDefault());

            Set<String> primaryAttrs = rule.requiredPrimaryAttributesOrDefault().isEmpty()
                    ? inferredPrimaryAttrs
                    : new LinkedHashSet<>(rule.requiredPrimaryAttributesOrDefault());

            Map<String, Set<String>> relatedAttrs = new LinkedHashMap<>();
            if (!rule.requiredRelatedAttributesOrDefault().isEmpty()) {
                rule.requiredRelatedAttributesOrDefault()
                        .forEach((k, v) -> relatedAttrs.put(k, new LinkedHashSet<>(v)));
            } else {
                relatedAttrs.putAll(inferredRelatedAttrs);
            }

            return new RuleMatchingSpec(
                    rule.ruleId(),
                    resolvedDomain,
                    rule.version(),
                    rule.isEnabledOrDefault(),
                    rule.priorityOrDefault(),
                    targets,
                    links,
                    relTypes,
                    primaryAttrs,
                    relatedAttrs,
                    rule.derivedProperty(),
                    rule.requireVerifiedLinkOrDefault()
            );
        }

        private static void extractFromExpression(
                String expr,
                Set<String> primaryAttrs,
                Map<String, Set<String>> relatedAttrs,
                Set<String> relatedTypes
        ) {
            if (expr == null || expr.isBlank()) {
                return;
            }
            Matcher relMatcher = RELATED_ATTR_PATTERN.matcher(expr);
            while (relMatcher.find()) {
                String objType = relMatcher.group(1);
                String prop = relMatcher.group(2);
                relatedTypes.add(objType);
                relatedAttrs.computeIfAbsent(objType, k -> new LinkedHashSet<>()).add(prop);
            }

            Matcher priMatcher = PRIMARY_ATTR_PATTERN.matcher(expr);
            while (priMatcher.find()) {
                primaryAttrs.add(priMatcher.group(1));
            }
        }

        private static Set<String> inferLinksFromRelatedTypes(
                Set<String> relatedTypes,
                Collection<ObjectSchema> objectDefs,
                Collection<LinkSchema> linkDefs
        ) {
            if (relatedTypes.isEmpty() || linkDefs == null || linkDefs.isEmpty()) {
                return Set.of();
            }
            // 若本体中仅存在唯一指向该目标对象类型的 Link，则可作为通用候选关系提示；
            // 若存在多条指向同一目标类型的 Link，则不盲目猜测，交由 rule.requiredLinks 显式指定
            Set<String> inferred = new LinkedHashSet<>();
            for (String targetType : relatedTypes) {
                List<LinkSchema> candidates = linkDefs.stream()
                        .filter(l -> targetType.equals(l.to()))
                        .toList();
                if (candidates.size() == 1) {
                    inferred.add(candidates.get(0).name());
                }
            }
            return inferred;
        }
    }

    /**
     * 通用匹配入口：根据第三步组装结果筛出匹配的 RuleSchema 列表
     * 按规则元数据判断：
     * ◦域是否一致
     * ◦主对象类型是否匹配
     * ◦需要的关联关系是否存在
     * ◦需要的关联对象类型是否存在
     * ◦主对象/关联对象所需属性是否齐全
     */
    public List<RuleSchema> matchRules(
            OntologySchema ontologySchema,
            LogicalQueryFactResult assembledResult
    ) {
        Collection<ObjectSchema> objectDefs = ontologySchema.objects();
        Collection<LinkSchema> linkDefs = ontologySchema.links();
        List<RuleSchema> candidateRules = ontologySchema.rules();
        String currentDomain = ontologySchema.domain();
        if (candidateRules == null || candidateRules.isEmpty()
                || assembledResult == null || assembledResult.primaryObject() == null) {
            return List.of();
        }

        AssembledBusinessObject primary = assembledResult.primaryObject();
        List<AssembledBusinessObject> related = assembledResult.relatedObjects() != null
                ? assembledResult.relatedObjects()
                : List.of();
        List<AssembledLinkRelation> links = assembledResult.links() != null
                ? assembledResult.links()
                : List.of();

        Map<String, Object> primaryAttrs = primary.attributes() != null
                ? primary.attributes()
                : Map.of();

        Map<String, List<Map<String, Object>>> relatedAttrsByType = related.stream()
                .filter(Objects::nonNull)
                .collect(Collectors.groupingBy(
                        AssembledBusinessObject::objectType,
                        Collectors.mapping(
                                obj -> obj.attributes() != null ? obj.attributes() : Map.<String, Object>of(),
                                Collectors.toList()
                        )
                ));

        return candidateRules.stream()
                .map(rule -> Map.entry(rule, RuleMatchingSpec.fromRuleDef(rule, currentDomain, objectDefs, linkDefs)))
                .filter(entry -> {
                    RuleMatchingSpec spec = entry.getValue();
                    if (!spec.enabled()) {
                        return false;
                    }
                    if (currentDomain != null && spec.domain() != null && !currentDomain.equals(spec.domain())) {
                        return false;
                    }
                    if (!spec.targetObjectTypes().contains("*")
                            && !spec.targetObjectTypes().contains(primary.objectType())) {
                        return false;
                    }

                    Set<String> availableLinkNames = links.stream()
                            .filter(l -> !spec.requireVerifiedLink() || l.isVerified())
                            .map(AssembledLinkRelation::linkName)
                            .collect(Collectors.toSet());

                    if (!spec.requiredLinks().isEmpty() && !availableLinkNames.containsAll(spec.requiredLinks())) {
                        return false;
                    }
                    if (!spec.requiredRelatedObjectTypes().isEmpty()
                            && !relatedAttrsByType.keySet().containsAll(spec.requiredRelatedObjectTypes())) {
                        return false;
                    }
                    if (!spec.requiredPrimaryAttributes().isEmpty()
                            && !primaryAttrs.keySet().containsAll(spec.requiredPrimaryAttributes())) {
                        return false;
                    }
                    for (Map.Entry<String, Set<String>> reqRel : spec.requiredRelatedAttributes().entrySet()) {
                        List<Map<String, Object>> instances = relatedAttrsByType.get(reqRel.getKey());
                        if (instances == null || instances.isEmpty()) {
                            return false;
                        }
                        boolean anyInstanceHasAllAttrs = instances.stream()
                                .anyMatch(attrs -> attrs.keySet().containsAll(reqRel.getValue()));
                        if (!anyInstanceHasAllAttrs) {
                            return false;
                        }
                    }
                    return true;
                })
                .sorted(Comparator.comparingInt(entry -> entry.getValue().priority()))
                .map(Map.Entry::getKey)
                .toList();
    }
}
