package com.item.platform.agent;

import java.util.*;

/** Converts the complete Tool input schema to the shared browser/WeCom form protocol. */
public final class ToolFormSchemas {
    private ToolFormSchemas() { }

    public static Map<String, Object> toForm(Map<String, Object> schema, String toolCode, String title) {
        Map<String, Object> form = new LinkedHashMap<String, Object>();
        form.put("formId", "tool-" + toolCode);
        form.put("toolName", toolCode);
        form.put("title", title);
        form.put("jsonSchema", schema);
        List<?> required = schema.get("required") instanceof List ? (List<?>) schema.get("required") : Collections.emptyList();
        List<Map<String, Object>> fields = new ArrayList<Map<String, Object>>();
        Object properties = schema.get("properties");
        if (properties instanceof Map) {
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) properties).entrySet()) {
                if (!(entry.getValue() instanceof Map)) continue;
                Map<?, ?> property = (Map<?, ?>) entry.getValue();
                String name = String.valueOf(entry.getKey());
                String type = property.get("type") == null ? "string" : String.valueOf(property.get("type"));
                Map<String, Object> field = new LinkedHashMap<String, Object>();
                field.put("name", name);
                field.put("label", property.containsKey("title") ? property.get("title") : name);
                field.put("type", type);
                field.put("required", required.contains(name));
                field.put("widget", property.containsKey("enum") ? "select" : "string".equals(type) ? "input" : type);
                for (String attribute : Arrays.asList("description", "format", "placeholder", "readOnly", "minLength", "maxLength",
                        "pattern", "minimum", "maximum", "minItems", "maxItems", "uniqueItems", "items")) {
                    if (property.containsKey(attribute)) field.put(attribute, property.get(attribute));
                }
                String[][] extensions = {{"x-context-source", "contextSource"}, {"x-options-source", "optionsSource"},
                        {"x-visible-when", "visibleWhen"}, {"x-required-when", "requiredWhen"},
                        {"x-label-when", "labelWhen"}, {"x-description-placement", "descriptionPlacement"}, {"x-hidden", "hidden"}};
                for (String[] extension : extensions) {
                    if (property.containsKey(extension[0])) field.put(extension[1], property.get(extension[0]));
                }
                if (property.containsKey("default")) field.put("defaultValue", property.get("default"));
                if ("textarea".equals(property.get("x-widget"))) field.put("widget", "textarea");
                if (property.get("enum") instanceof List) {
                    List<?> values = (List<?>) property.get("enum");
                    List<?> labels = property.get("x-enum-labels") instanceof List ? (List<?>) property.get("x-enum-labels") : values;
                    List<Map<String, Object>> options = new ArrayList<Map<String, Object>>();
                    for (int i = 0; i < values.size(); i++) {
                        Map<String, Object> option = new LinkedHashMap<String, Object>();
                        option.put("value", values.get(i));
                        option.put("label", i < labels.size() ? labels.get(i) : values.get(i));
                        options.add(option);
                    }
                    field.put("options", options);
                }
                fields.add(field);
            }
        }
        form.put("fields", fields);
        return form;
    }
}

