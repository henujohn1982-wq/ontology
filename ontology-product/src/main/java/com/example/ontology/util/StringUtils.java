package com.example.ontology.util;

import java.util.Map;

public class StringUtils {
    public static String textValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    public static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    public static String removeTextValue(Map<String, Object> props, String key) {
        return textValue(props.remove(key));
    }
    public static String toStringOrNull(Object val) {
        return val == null ? null : String.valueOf(val);
    }
}
