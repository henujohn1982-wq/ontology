package com.example.ontology.service.orderproduct;

import com.example.ontology.dto.logical.LogicalQueryRequest.*;
import com.example.ontology.model.OntologySchema.*;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.stream.Collectors;

@Component
public class LogicalQueryValidator {

    private static final Set<String> SUPPORTED_OPERATORS = Set.of("EQ", "NE", "IN");



    private Set<String> extractPropertyNames(ObjectSchema schema) {
        if (schema.properties() == null) {
            return Collections.emptySet();
        }
        return schema.properties().stream()
                .map(PropertySchema::name)
                .collect(Collectors.toSet());
    }

    private void validatePropertiesAndFilters(
            String objectType,
            Set<String> allowedProps,
            List<String> selectProps,
            List<FilterCondition> filters,
            List<String> violations
    ) {
        if (selectProps != null) {
            for (String prop : selectProps) {
                if (!allowedProps.contains(prop)) {
                    violations.add("对象 '" + objectType + "' 不允许查询或不存在属性: " + prop);
                }
            }
        }
        if (filters != null) {
            for (FilterCondition filter : filters) {
                if (!allowedProps.contains(filter.getField())) {
                    violations.add("对象 '" + objectType + "' 不允许按属性过滤: " + filter.getField());
                }
                if (filter.getOperator() == null || !SUPPORTED_OPERATORS.contains(filter.getOperator().toUpperCase())) {
                    violations.add("不支持的过滤操作符 '" + filter.getOperator() + "'（字段: " + filter.getField() + "）");
                }
            }
        }
    }
}
