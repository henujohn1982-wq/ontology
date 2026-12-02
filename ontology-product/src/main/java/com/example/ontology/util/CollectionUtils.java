package com.example.ontology.util;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.util.*;
import java.util.stream.Collectors;

@Slf4j
public class CollectionUtils {
    private static final ObjectMapper objectMapper = new ObjectMapper();
    public static <T> List<T> safeList(List<T> list) {
        return list == null ? List.of() : list;
    }

    @SuppressWarnings("unchecked")
    public static List<String> toStringList(Object value) {
        if (value instanceof List<?> rawList) {
            return rawList.stream()
                    .filter(Objects::nonNull)
                    .map(String::valueOf)
                    .toList();
        }
        return List.of();
    }

    public static Map<String, Object> parseJsonMap(String json) {
        if (json == null || json.isBlank()) {
            return Collections.emptyMap();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (IOException e) {
            log.warn("解析 Neo4j parametersJson 失败: {}", json, e);
            return Collections.emptyMap();
        }
    }
    @SuppressWarnings("unchecked")
    public static Map<String, Object> toMutableMap(Object value) {
        if (!(value instanceof Map<?, ?> rawMap)) {
            return new LinkedHashMap<>();
        }
        Map<String, Object> map = new LinkedHashMap<>();
        rawMap.forEach((key, item) -> map.put(String.valueOf(key), Neo4jUtils.normalizeNeo4jValue(item)));
        return map;
    }

}
