package com.example.ontology.util;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

public class Neo4jUtils {
    public static Object normalizeNeo4jValue(Object value) {
        if (value instanceof Map<?, ?> nestedMap) {
            Map<String, Object> converted = new LinkedHashMap<>();
            nestedMap.forEach((key, item) -> converted.put(String.valueOf(key), normalizeNeo4jValue(item)));
            return converted;
        }
        if (value instanceof Collection<?> collection) {
            return collection.stream().map(Neo4jUtils::normalizeNeo4jValue).toList();
        }
        return value == null ? null : value.toString().contains("T") ? value.toString() : value;
    }
    public static  String toNeo4jRelType(String linkName) {
        return linkName.replaceAll("([a-z])([A-Z]+)", "$1_$2").toUpperCase();
    }
}
