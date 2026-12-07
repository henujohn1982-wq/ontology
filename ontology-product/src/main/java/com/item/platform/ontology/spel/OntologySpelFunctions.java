package com.item.platform.ontology.spel;

import com.item.platform.model.LogicalQueryFactResult.*;

import java.lang.reflect.Array;
import java.util.Collection;
import java.util.List;
import java.util.Objects;

public final class OntologySpelFunctions {

    private OntologySpelFunctions() {}

    /**
     * 集合/数组/字符串包含判断（若 required 为 null 或空串，视为无需特殊要求，返回 true）
     * 用法：#contains(MaintenanceEngineer.certifications, Equipment.requiredCertification)
     */
    public static boolean contains(Object container, Object target) {
        if (target == null || String.valueOf(target).isBlank()) {
            return true;
        }
        if (container == null) {
            return false;
        }
        String expected = String.valueOf(target);
        if (container instanceof Collection<?> col) {
            return col.stream().anyMatch(item -> Objects.equals(String.valueOf(item), expected));
        }
        if (container.getClass().isArray()) {
            int len = Array.getLength(container);
            for (int i = 0; i < len; i++) {
                if (Objects.equals(String.valueOf(Array.get(container, i)), expected)) {
                    return true;
                }
            }
            return false;
        }
        return String.valueOf(container).contains(expected);
    }

    /**
     * 核验主对象与关联对象之间是否存在已核验的指定 Link
     * 用法：#linkVerified(#primary, #relatedObjects, #links, 'dependsOnEquipment')
     */
    public static boolean linkVerified(
            AssembledBusinessObject primary,
            List<AssembledBusinessObject> relatedObjects,
            List<AssembledLinkRelation> links,
            String linkName
    ) {
        if (links == null || links.isEmpty() || linkName == null) {
            return false;
        }
        return links.stream()
                .filter(l -> linkName.equals(l.linkName()) && l.isVerified())
                .filter(l -> primary == null
                        || (primary.objectType().equals(l.fromObjectType()) && primary.canonicalId().equals(l.fromCanonicalId())))
                .anyMatch(l -> relatedObjects == null || relatedObjects.isEmpty()
                        || relatedObjects.stream().anyMatch(r ->
                        r.objectType().equals(l.toObjectType()) && r.canonicalId().equals(l.toCanonicalId())));
    }

    /**
     * 判断某类关联对象列表中是否存在任一实例的指定属性等于期望值
     * 用法：#anyMatch(#related['Equipment'], 'status', '故障停机')
     */
    public static boolean anyMatch(List<AssembledBusinessObject> objects, String property, Object expectedValue) {
        if (objects == null || objects.isEmpty() || property == null) {
            return false;
        }
        return objects.stream().anyMatch(obj -> {
            Object actual = obj.attributes() != null ? obj.attributes().get(property) : null;
            return Objects.equals(String.valueOf(actual), String.valueOf(expectedValue));
        });
    }
}
