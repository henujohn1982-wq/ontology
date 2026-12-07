package com.item.platform.ontology.spel;

import com.item.platform.model.LogicalQueryFactResult;
import com.item.platform.model.LogicalQueryFactResult.*;
import com.item.platform.model.OntologySchema;
import com.item.platform.model.OntologySchema.*;
import com.item.platform.model.RuleEvaluationResult;
import com.item.platform.model.RuleEvaluationResult.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.expression.spel.SpelNode;
import org.springframework.expression.spel.ast.*;
import org.springframework.expression.spel.standard.SpelExpression;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Slf4j
@Service
public class SpelRuleMatcher {
    private static final Pattern CONTAINS_SUGAR_PATTERN =
            Pattern.compile("([a-zA-Z0-9_.#'\\[\\]]+)\\s+contains\\s+([a-zA-Z0-9_.#'\"\\[\\]]+)");

    private final SpelExpressionParser parser = new SpelExpressionParser();
    private final Map<String, SpelExpression> compiledCache = new ConcurrentHashMap<>();

    /**
     * 编译后的规则匹配规约（合并显式配置 + AST 自动推导）
     */
    private record CompiledRuleSpec(
            String domain,
            int priority,
            String derivedProperty,
            boolean requireVerifiedLink,
            Set<String> targetObjectTypes,
            List<String> requiredLinks,
            Set<String> requiredRelatedObjectTypes,
            Set<String> requiredPrimaryAttributes,
            Map<String, Set<String>> requiredRelatedAttributes
    ) {}

    /**
     * 匹配适用于当前已组装逻辑事实结果的规则列表（按 priority 升序返回）
     */
    public List<RuleSchema> matchRules(OntologySchema ontologySchema, LogicalQueryFactResult assembled) {
        if (ontologySchema == null || assembled == null || assembled.primaryObject() == null) {
            return List.of();
        }
        String domain = ontologySchema.domain();
        List<RuleSchema> candidateRules = ontologySchema.rules() != null ? ontologySchema.rules() : List.of();
        Collection<ObjectSchema> objectDefs = ontologySchema.objects() != null ? ontologySchema.objects() : List.of();
        Collection<LinkSchema> linkDefs = ontologySchema.links() != null ? ontologySchema.links() : List.of();

        Set<String> knownObjectTypes = objectDefs.stream()
                .map(ObjectSchema::name)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

        Map<String, LinkSchema> linkDefMap = linkDefs.stream()
                .filter(Objects::nonNull)
                .filter(l -> l.name() != null)
                .collect(Collectors.toMap(LinkSchema::name, l -> l, (a, b) -> a));

        AssembledBusinessObject primary = assembled.primaryObject();
        List<AssembledBusinessObject> related = assembled.relatedObjects() != null
                ? assembled.relatedObjects()
                : List.of();
        List<AssembledLinkRelation> links = assembled.links() != null
                ? assembled.links()
                : List.of();

        Map<String, Object> primaryAttrs = primary.attributes() != null ? primary.attributes() : Map.of();
        Map<String, List<Map<String, Object>>> relatedAttrsByType = related.stream()
                .filter(Objects::nonNull)
                .filter(o -> o.objectType() != null)
                .collect(Collectors.groupingBy(
                        AssembledBusinessObject::objectType,
                        Collectors.mapping(
                                obj -> obj.attributes() != null ? obj.attributes() : Map.<String, Object>of(),
                                Collectors.toList()
                        )
                ));

        return candidateRules.stream()
                .filter(Objects::nonNull)
                .filter(RuleSchema::isEnabledOrDefault)
                .map(rule -> Map.entry(
                        rule,
                        buildCompiledSpec(rule, domain, knownObjectTypes, linkDefMap)
                ))
                .filter(entry -> matchesSpec(
                        entry.getValue(), domain, primary, primaryAttrs, relatedAttrsByType, links
                ))
                .sorted(Comparator.comparingInt(entry -> entry.getValue().priority()))
                .map(Map.Entry::getKey)
                .toList();
    }

    private CompiledRuleSpec buildCompiledSpec(
            RuleSchema rule,
            String currentDomain,
            Set<String> knownObjectTypes,
            Map<String, LinkSchema> linkDefMap
    ) {
        String effectiveDomain = (rule.domain() != null && !rule.domain().isBlank())
                ? rule.domain()
                : currentDomain;

        Set<String> targetObjectTypes = new LinkedHashSet<>(rule.targetObjectTypesOrDefault());
        List<String> requiredLinks = new ArrayList<>(rule.requiredLinksOrDefault());
        Set<String> requiredRelatedTypes = new LinkedHashSet<>(rule.requiredRelatedObjectTypesOrDefault());
        Set<String> requiredPrimaryAttrs = new LinkedHashSet<>(rule.requiredPrimaryAttributesOrDefault());
        Map<String, Set<String>> requiredRelatedAttrs = new LinkedHashMap<>();

        if (rule.requiredRelatedAttributes() != null) {
            rule.requiredRelatedAttributes().forEach((k, v) -> {
                if (k != null && v != null) {
                    requiredRelatedAttrs.computeIfAbsent(k, key -> new LinkedHashSet<>()).addAll(v);
                }
            });
        }

        // 从 SpEL 表达式 AST 自动提取依赖对象、关系与属性
        if (rule.conditionExpression() != null && !rule.conditionExpression().isBlank()) {
            extractDependenciesFromSpel(
                    rule.conditionExpression(),
                    knownObjectTypes,
                    linkDefMap,
                    targetObjectTypes,
                    requiredLinks,
                    requiredRelatedTypes,
                    requiredPrimaryAttrs,
                    requiredRelatedAttrs
            );
        }

        // 若声明了 requiredLinks 且未显式声明 requiredRelatedObjectTypes，可从 LinkDef 补全终点对象类型
        for (String linkName : requiredLinks) {
            LinkSchema linkDef = linkDefMap.get(linkName);
            if (linkDef != null) {
                if (targetObjectTypes.isEmpty() && linkDef.from() != null) {
                    targetObjectTypes.add(linkDef.from());
                }
                if (linkDef.to() != null && requiredRelatedAttrs.containsKey(linkDef.to())) {
                    requiredRelatedTypes.add(linkDef.to());
                }
            }
        }

        // 去重保持顺序
        List<String> distinctLinks = requiredLinks.stream().distinct().toList();

        return new CompiledRuleSpec(
                effectiveDomain,
                rule.priorityOrDefault(),
                rule.derivedProperty(),
                rule.requireVerifiedLinkOrDefault(),
                targetObjectTypes,
                distinctLinks,
                requiredRelatedTypes,
                requiredPrimaryAttrs,
                requiredRelatedAttrs
        );
    }

    private void extractDependenciesFromSpel(
            String rawExpression,
            Set<String> knownObjectTypes,
            Map<String, LinkSchema> linkDefMap,
            Set<String> targetObjectTypes,
            List<String> requiredLinks,
            Set<String> requiredRelatedTypes,
            Set<String> requiredPrimaryAttrs,
            Map<String, Set<String>> requiredRelatedAttrs
    ) {
        String normalized = normalizeSugar(rawExpression.trim());
        SpelExpression expr = compiledCache.computeIfAbsent(
                normalized,
                key -> (SpelExpression) parser.parseExpression(key)
        );

        SpelNode ast = expr.getAST();
        if (ast != null) {
            walkSpelAst(
                    ast,
                    knownObjectTypes,
                    linkDefMap,
                    targetObjectTypes,
                    requiredLinks,
                    requiredRelatedTypes,
                    requiredPrimaryAttrs,
                    requiredRelatedAttrs
            );
        }
    }

    private void walkSpelAst(
            SpelNode node,
            Set<String> knownObjectTypes,
            Map<String, LinkSchema> linkDefMap,
            Set<String> targetObjectTypes,
            List<String> requiredLinks,
            Set<String> requiredRelatedTypes,
            Set<String> requiredPrimaryAttrs,
            Map<String, Set<String>> requiredRelatedAttrs
    ) {
        if (node == null) {
            return;
        }

        // 处理链式属性访问，如 primary.status / related.Equipment.status / Equipment.status / links.dependsOnEquipment.verified
        if (node instanceof CompoundExpression compound) {
            List<String> chain = extractPropertyChain(compound);
            if (!chain.isEmpty()) {
                applyPropertyChain(
                        chain,
                        knownObjectTypes,
                        linkDefMap,
                        targetObjectTypes,
                        requiredLinks,
                        requiredRelatedTypes,
                        requiredPrimaryAttrs,
                        requiredRelatedAttrs
                );
                return;
            }
        }

        // 处理自定义函数调用，如 #linkVerified(#primary, #relatedObjects, #links, 'dependsOnEquipment') 或 #anyMatch(#related['Equipment'], 'status', '故障停机')
        if (node instanceof MethodReference methodRef) {
            handleMethodReference(
                    methodRef,
                    requiredLinks,
                    requiredRelatedTypes,
                    requiredRelatedAttrs
            );
        }

        int childCount = node.getChildCount();
        for (int i = 0; i < childCount; i++) {
            walkSpelAst(
                    node.getChild(i),
                    knownObjectTypes,
                    linkDefMap,
                    targetObjectTypes,
                    requiredLinks,
                    requiredRelatedTypes,
                    requiredPrimaryAttrs,
                    requiredRelatedAttrs
            );
        }
    }

    private List<String> extractPropertyChain(SpelNode node) {
        List<String> chain = new ArrayList<>();
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            SpelNode child = node.getChild(i);
            if (child instanceof PropertyOrFieldReference propRef) {
                chain.add(propRef.getName());
            } else if (child instanceof Indexer indexer) {
                if (indexer.getChildCount() > 0 && indexer.getChild(0) instanceof StringLiteral strLit) {
                    chain.add(strLit.getLiteralValue().getValue().toString());
                } else {
                    return List.of();
                }
            } else if (child instanceof CompoundExpression nested) {
                List<String> sub = extractPropertyChain(nested);
                if (sub.isEmpty()) {
                    return List.of();
                }
                chain.addAll(sub);
            } else {
                return List.of();
            }
        }
        return chain;
    }

    private void applyPropertyChain(
            List<String> chain,
            Set<String> knownObjectTypes,
            Map<String, LinkSchema> linkDefMap,
            Set<String> targetObjectTypes,
            List<String> requiredLinks,
            Set<String> requiredRelatedTypes,
            Set<String> requiredPrimaryAttrs,
            Map<String, Set<String>> requiredRelatedAttrs
    ) {
        String head = chain.get(0);

        // 1. primary.<attr>
        if ("primary".equals(head) && chain.size() >= 2) {
            requiredPrimaryAttrs.add(chain.get(1));
            return;
        }

        // 2. related.<ObjectType>.<attr>
        if ("related".equals(head) && chain.size() >= 3) {
            String relType = chain.get(1);
            String attr = chain.get(2);
            requiredRelatedTypes.add(relType);
            requiredRelatedAttrs.computeIfAbsent(relType, k -> new LinkedHashSet<>()).add(attr);
            return;
        }

        // 3. links.<linkName>.verified
        if ("links".equals(head) && chain.size() >= 2) {
            String linkName = chain.get(1);
            requiredLinks.add(linkName);
            LinkSchema linkDef = linkDefMap.get(linkName);
            if (linkDef != null && targetObjectTypes.isEmpty() && linkDef.from() != null) {
                targetObjectTypes.add(linkDef.from());
            }
            return;
        }

        // 4. 关联对象简写：如 Equipment.status
        if (knownObjectTypes.contains(head) && chain.size() >= 2) {
            String attr = chain.get(1);
            requiredRelatedTypes.add(head);
            requiredRelatedAttrs.computeIfAbsent(head, k -> new LinkedHashSet<>()).add(attr);
            return;
        }

        // 5. 裸属性名简写（排除已知对象名、links、related、primary）：如 status != '已完成'
        if (chain.size() == 1
                && !knownObjectTypes.contains(head)
                && !"links".equals(head)
                && !"related".equals(head)
                && !"primary".equals(head)) {
            requiredPrimaryAttrs.add(head);
        }
    }

    private void handleMethodReference(
            MethodReference methodRef,
            List<String> requiredLinks,
            Set<String> requiredRelatedTypes,
            Map<String, Set<String>> requiredRelatedAttrs
    ) {
        String methodName = methodRef.getName();
        int childCount = methodRef.getChildCount();

        // #linkVerified(#primary, #relatedObjects, #links, 'dependsOnEquipment')
        if ("linkVerified".equals(methodName) && childCount >= 4) {
            SpelNode arg4 = methodRef.getChild(3);
            if (arg4 instanceof StringLiteral strLit) {
                Object val = strLit.getLiteralValue().getValue();
                if (val != null) {
                    requiredLinks.add(val.toString());
                }
            }
        }

        // #anyMatch(#related['Equipment'], 'status', '故障停机')
        if ("anyMatch".equals(methodName) && childCount >= 2) {
            SpelNode arg1 = methodRef.getChild(0);
            SpelNode arg2 = methodRef.getChild(1);
            String relType = extractRelatedTypeFromArg(arg1);
            String propName = (arg2 instanceof StringLiteral strLit)
                    ? Objects.toString(strLit.getLiteralValue().getValue(), null)
                    : null;
            if (relType != null) {
                requiredRelatedTypes.add(relType);
                if (propName != null && !propName.isBlank()) {
                    requiredRelatedAttrs.computeIfAbsent(relType, k -> new LinkedHashSet<>()).add(propName);
                }
            }
        }
    }

    private String extractRelatedTypeFromArg(SpelNode node) {
        if (node == null) {
            return null;
        }
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            SpelNode child = node.getChild(i);
            if (child instanceof Indexer indexer && indexer.getChildCount() > 0
                    && indexer.getChild(0) instanceof StringLiteral strLit) {
                return Objects.toString(strLit.getLiteralValue().getValue(), null);
            }
            String nested = extractRelatedTypeFromArg(child);
            if (nested != null) {
                return nested;
            }
        }
        return null;
    }

    private String normalizeSugar(String expr) {
        Matcher matcher = CONTAINS_SUGAR_PATTERN.matcher(expr);
        StringBuffer sb = new StringBuffer();
        while (matcher.find()) {
            String left = matcher.group(1).trim();
            String right = matcher.group(2).trim();
            matcher.appendReplacement(sb, Matcher.quoteReplacement("#contains(" + left + ", " + right + ")"));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    private boolean matchesSpec(
            CompiledRuleSpec spec,
            String currentDomain,
            AssembledBusinessObject primary,
            Map<String, Object> primaryAttrs,
            Map<String, List<Map<String, Object>>> relatedAttrsByType,
            List<AssembledLinkRelation> links
    ) {
        if (spec == null || primary == null) {
            return false;
        }

        // 1. 领域匹配
        if (spec.domain() != null && !spec.domain().isBlank()
                && currentDomain != null && !currentDomain.isBlank()
                && !spec.domain().equalsIgnoreCase(currentDomain)) {
            return false;
        }

        // 2. 主对象类型匹配
        Set<String> targetTypes = spec.targetObjectTypes();
        if (targetTypes != null && !targetTypes.isEmpty()) {
            if (primary.objectType() == null || !targetTypes.contains(primary.objectType())) {
                return false;
            }
        }

        List<AssembledLinkRelation> safeLinks = links != null ? links : List.of();
        Map<String, List<Map<String, Object>>> safeRelatedByType =
                relatedAttrsByType != null ? relatedAttrsByType : Map.of();
        Map<String, Object> safePrimaryAttrs = primaryAttrs != null ? primaryAttrs : Map.of();

        // 3. 所需关联关系边（requiredLinks）与已核验状态（requireVerifiedLink）校验
        List<String> requiredLinks = spec.requiredLinks();
        if (requiredLinks != null && !requiredLinks.isEmpty()) {
            for (String reqLinkName : requiredLinks) {
                List<AssembledLinkRelation> matchedEdges = safeLinks.stream()
                        .filter(Objects::nonNull)
                        .filter(link -> reqLinkName.equals(link.linkName()))
                        .filter(link -> link.fromObjectType() == null
                                || Objects.equals(primary.objectType(), link.fromObjectType()))
                        .filter(link -> link.fromCanonicalId() == null
                                || Objects.equals(primary.canonicalId(), link.fromCanonicalId()))
                        .toList();

                if (matchedEdges.isEmpty()) {
                    return false;
                }

                if (spec.requireVerifiedLink()) {
                    boolean hasVerified = matchedEdges.stream()
                            .anyMatch(AssembledLinkRelation::isVerified);
                    if (!hasVerified) {
                        return false;
                    }
                }
            }
        }

        // 4. 所需关联对象类型（requiredRelatedObjectTypes）校验
        Set<String> requiredRelatedTypes = spec.requiredRelatedObjectTypes();
        if (requiredRelatedTypes != null && !requiredRelatedTypes.isEmpty()) {
            for (String relType : requiredRelatedTypes) {
                List<Map<String, Object>> instances = safeRelatedByType.get(relType);
                if (instances == null || instances.isEmpty()) {
                    return false;
                }
            }
        }

        // 5. 主对象属性（requiredPrimaryAttributes）存在性校验
        Set<String> requiredPrimaryAttrs = spec.requiredPrimaryAttributes();
        if (requiredPrimaryAttrs != null && !requiredPrimaryAttrs.isEmpty()) {
            for (String attrName : requiredPrimaryAttrs) {
                if (attrName.equals(spec.derivedProperty())) {
                    continue;
                }
                if (!safePrimaryAttrs.containsKey(attrName)) {
                    return false;
                }
            }
        }

        // 6. 关联对象属性（requiredRelatedAttributes）存在性校验
        Map<String, Set<String>> requiredRelatedAttrs = spec.requiredRelatedAttributes();
        if (requiredRelatedAttrs != null && !requiredRelatedAttrs.isEmpty()) {
            for (Map.Entry<String, Set<String>> entry : requiredRelatedAttrs.entrySet()) {
                String relType = entry.getKey();
                Set<String> reqProps = entry.getValue();
                if (reqProps == null || reqProps.isEmpty()) {
                    continue;
                }

                List<Map<String, Object>> instances = safeRelatedByType.get(relType);
                if (instances == null || instances.isEmpty()) {
                    return false;
                }

                boolean anyInstanceHasAllProps = instances.stream()
                        .filter(Objects::nonNull)
                        .anyMatch(attrs -> reqProps.stream().allMatch(attrs::containsKey));

                if (!anyInstanceHasAllProps) {
                    return false;
                }
            }
        }

        return true;
    }

    private Object resolveDerivedValue(RuleSchema rule, boolean matched) {
        if (matched) {
            return rule.onTrueValue() != null ? rule.onTrueValue() : Boolean.TRUE;
        }
        return rule.onFalseValue() != null ? rule.onFalseValue() : Boolean.FALSE;
    }

    private List<AssembledLinkRelation> filterRelevantLinks(RuleSchema rule, List<AssembledLinkRelation> allLinks) {
        if (allLinks == null || allLinks.isEmpty()) {
            return List.of();
        }
        List<String> reqLinks = rule.requiredLinksOrDefault();
        if (reqLinks.isEmpty()) {
            return allLinks;
        }
        return allLinks.stream()
                .filter(l -> reqLinks.contains(l.linkName()))
                .toList();
    }

    private Map<String, Object> buildFlatSupportingFacts(
            RuleEvaluationResult outcome,
            List<ReferencedFactSnapshot> usedFacts,
            List<AssembledLinkRelation> relevantLinks
    ) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("targetObjectType", outcome.targetObjectType());
        map.put("targetCanonicalId", outcome.targetCanonicalId());
        map.put("conditionExpression", outcome.expressionUsed());
        map.put("matched", outcome.matched());
        map.put("derivedProperty", outcome.derivedProperty());
        map.put("derivedValue", outcome.derivedValue());
        map.put("referencedFacts", usedFacts);
        map.put("supportingLinks", relevantLinks);
        return map;
    }
}
