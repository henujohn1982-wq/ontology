package com.item.platform.ontology.spel;

import com.item.platform.model.LogicalQueryFactResult.*;
import com.item.platform.model.RuleEvaluationResult.*;
import org.springframework.expression.AccessException;
import org.springframework.expression.EvaluationContext;
import org.springframework.expression.PropertyAccessor;
import org.springframework.expression.TypedValue;

import java.util.*;
import java.util.stream.Collectors;

public class OntologyFactPropertyAccessor implements PropertyAccessor {

    /**
     * 根对象容器：承载主对象、关联对象分组、关系边以及本次求值的事实读取审计轨迹
     */
    public static class FactRootObject {
        private final AssembledBusinessObject primary;
        private final Map<String, List<AssembledBusinessObject>> relatedByType;
        private final List<AssembledBusinessObject> allRelated;
        private final List<AssembledLinkRelation> links;
        private final List<ReferencedFactSnapshot> accessedFacts = new ArrayList<>();

        public FactRootObject(
                AssembledBusinessObject primary,
                List<AssembledBusinessObject> related,
                List<AssembledLinkRelation> links
        ) {
            this.primary = primary;
            this.allRelated = related != null ? related : List.of();
            this.links = links != null ? links : List.of();
            this.relatedByType = new LinkedHashMap<>();
            for (AssembledBusinessObject obj : this.allRelated) {
                if (obj != null && obj.objectType() != null) {
                    this.relatedByType.computeIfAbsent(obj.objectType(), k -> new ArrayList<>()).add(obj);
                }
            }
        }

        public AssembledBusinessObject getPrimary() { return primary; }
        public Map<String, List<AssembledBusinessObject>> getRelatedByType() { return relatedByType; }
        public List<AssembledBusinessObject> getAllRelated() { return allRelated; }
        public List<AssembledLinkRelation> getLinks() { return links; }
        public List<ReferencedFactSnapshot> getAccessedFacts() { return accessedFacts; }

        void record(String path, AssembledBusinessObject obj, String prop, Object val) {
            accessedFacts.add(new ReferencedFactSnapshot(
                    path,
                    obj.objectType(),
                    obj.canonicalId(),
                    prop,
                    val,
                    obj.provenance() != null ? obj.provenance().sourceSystem() : null,
                    obj.provenance() != null ? obj.provenance().observedAt() : null,
                    obj.provenance() != null ? obj.provenance().freshnessStatus() : null
            ));
        }
    }

    /**
     * 命名空间包装节点：支持 primary.xxx / related.Equipment.xxx / Equipment.xxx / links.dependsOnEquipment.verified
     */
    public record NamespaceNode(
            String kind, // PRIMARY | RELATED_ROOT | OBJECT_TYPE | LINKS_ROOT | LINK_NAME
            String name,
            FactRootObject root
    ) {}

    @Override
    public Class<?>[] getSpecificTargetClasses() {
        return new Class<?>[]{FactRootObject.class, NamespaceNode.class, AssembledBusinessObject.class};
    }

    @Override
    public boolean canRead(EvaluationContext context, Object target, String name) {
        return target instanceof FactRootObject
                || target instanceof NamespaceNode
                || target instanceof AssembledBusinessObject;
    }

    @Override
    public TypedValue read(EvaluationContext context, Object target, String name) throws AccessException {
        // 1. 根节点分发：支持 primary / related / links / 关联对象类型简写（如 Equipment）/ 主对象属性简写（如 status）
        if (target instanceof FactRootObject root) {
            if ("primary".equals(name)) {
                return new TypedValue(new NamespaceNode("PRIMARY", "primary", root));
            }
            if ("related".equals(name)) {
                return new TypedValue(new NamespaceNode("RELATED_ROOT", "related", root));
            }
            if ("links".equals(name)) {
                return new TypedValue(new NamespaceNode("LINKS_ROOT", "links", root));
            }
            // 简写 1：直接写关联对象类型名，如 Equipment.status
            if (root.getRelatedByType().containsKey(name)) {
                return new TypedValue(new NamespaceNode("OBJECT_TYPE", name, root));
            }
            // 简写 2：直接写主对象属性名，如 status != '已完成'
            if (root.getPrimary() != null) {
                Object val = root.getPrimary().attributes() != null
                        ? root.getPrimary().attributes().get(name)
                        : null;
                root.record("primary." + name, root.getPrimary(), name, val);
                return new TypedValue(val);
            }
            return TypedValue.NULL;
        }

        // 2. 命名空间节点解析
        if (target instanceof NamespaceNode node) {
            FactRootObject root = node.root();
            return switch (node.kind()) {
                case "PRIMARY" -> {
                    AssembledBusinessObject p = root.getPrimary();
                    if (p == null) yield TypedValue.NULL;
                    Object val = p.attributes() != null ? p.attributes().get(name) : null;
                    root.record("primary." + name, p, name, val);
                    yield new TypedValue(val);
                }
                case "RELATED_ROOT" -> new TypedValue(new NamespaceNode("OBJECT_TYPE", name, root));
                case "OBJECT_TYPE" -> {
                    List<AssembledBusinessObject> list = root.getRelatedByType().getOrDefault(node.name(), List.of());
                    if (list.isEmpty()) yield TypedValue.NULL;
                    // 单实例直接取值并记录；多实例取首个并记录（多实例精确筛选可用 #anyMatch）
                    AssembledBusinessObject first = list.get(0);
                    Object val = first.attributes() != null ? first.attributes().get(name) : null;
                    root.record("related." + node.name() + "." + name, first, name, val);
                    yield new TypedValue(val);
                }
                case "LINKS_ROOT" -> new TypedValue(new NamespaceNode("LINK_NAME", name, root));
                case "LINK_NAME" -> {
                    if ("verified".equals(name)) {
                        boolean verified = resolveLinkVerified(root, node.name());
                        yield new TypedValue(verified);
                    }
                    yield TypedValue.NULL;
                }
                default -> TypedValue.NULL;
            };
        }

        // 3. 直接读取 AssembledBusinessObject 属性
        if (target instanceof AssembledBusinessObject obj) {
            Object val = obj.attributes() != null ? obj.attributes().get(name) : null;
            return new TypedValue(val);
        }

        return TypedValue.NULL;
    }

    private boolean resolveLinkVerified(FactRootObject root, String linkName) {
        Set<String> relatedKeys = root.getAllRelated().stream()
                .map(o -> o.objectType() + ":" + o.canonicalId())
                .collect(Collectors.toSet());

        AssembledBusinessObject primary = root.getPrimary();
        List<AssembledLinkRelation> matched = root.getLinks().stream()
                .filter(l -> linkName.equals(l.linkName()))
                .filter(l -> primary == null
                        || (primary.objectType().equals(l.fromObjectType()) && primary.canonicalId().equals(l.fromCanonicalId())))
                .filter(l -> relatedKeys.isEmpty()
                        || relatedKeys.contains(l.toObjectType() + ":" + l.toCanonicalId()))
                .toList();

        boolean verified = matched.stream().anyMatch(AssembledLinkRelation::isVerified);
        root.getAccessedFacts().add(new ReferencedFactSnapshot(
                "links." + linkName + ".verified",
                "Link:" + linkName,
                matched.isEmpty() ? "NONE" : matched.get(0).fromCanonicalId() + "->" + matched.get(0).toCanonicalId(),
                "verified",
                verified,
                matched.isEmpty() ? null : matched.get(0).sourceSystem(),
                null,
                null
        ));
        return verified;
    }

    @Override
    public boolean canWrite(EvaluationContext context, Object target, String name) {
        return false; // 严格只读沙箱
    }

    @Override
    public void write(EvaluationContext context, Object target, String name, Object newValue) {
        throw new UnsupportedOperationException("Rule evaluation context is read-only");
    }
}
