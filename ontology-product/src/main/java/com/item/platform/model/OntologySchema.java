package com.item.platform.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Builder;

import java.util.List;
import java.util.Map;

@Builder
@JsonIgnoreProperties(ignoreUnknown = true)
public record OntologySchema(
        String ontologyVersion,
        String domain,
        List<ObjectSchema> objects,
        List<LinkSchema> links,
        List<RuleSchema> rules,
        List<ActionSchema> actions
) {
    @Builder
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ObjectSchema(
            String name,
            String description,
            String domain,
            String primaryKey,
            List<PropertySchema> properties,
            List<String> allowedRoles
    ) {}

    @Builder
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PropertySchema(
            String name,
            String type,
            String source,
            String description,
            String category,
            List<String> values,
            List<String> allowedRoles
    ) {}

    @Builder
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record LinkSchema(
            String name,
            String from,//fromObjectType
            String to,//toObjectType
            String domain,
            String cardinality,// ONE_TO_ONE | MANY_TO_ONE | ONE_TO_MANY | MANY_TO_MANY
            String description
    ) {}

    @Builder
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RuleSchema(
            String ruleId,
            String version,
            String domain,
            String description,
            Boolean enabled,
            Integer priority,
            String ruleType,
            List<String> targetObjectTypes,
            List<String> requiredLinks,
            List<String> requiredRelatedObjectTypes,
            List<String> requiredPrimaryAttributes,
            Map<String, List<String>> requiredRelatedAttributes,
            String derivedProperty,
            String derivedValueType,
            String conditionExpression,
            Object onTrueValue,
            Object onFalseValue,
            Boolean requireVerifiedLink,
            FreshnessPolicy freshnessPolicy,
            List<String> allowedRoles
    ) {
        @JsonIgnoreProperties(ignoreUnknown = true)
        @JsonInclude(JsonInclude.Include.NON_NULL)
        public record FreshnessPolicy(
                Boolean warnOnStale,
                Boolean blockOnExpired
        ) {}

        public boolean isEnabledOrDefault() {
            return enabled == null || enabled;
        }

        public int priorityOrDefault() {
            return priority != null ? priority : 100;
        }

        public boolean requireVerifiedLinkOrDefault() {
            return requireVerifiedLink == null || requireVerifiedLink;
        }

        public List<String> targetObjectTypesOrDefault() {
            return (targetObjectTypes == null || targetObjectTypes.isEmpty())
                    ? List.of("*")
                    : targetObjectTypes;
        }

        public List<String> requiredLinksOrDefault() {
            return requiredLinks != null ? requiredLinks : List.of();
        }

        public List<String> requiredRelatedObjectTypesOrDefault() {
            return requiredRelatedObjectTypes != null ? requiredRelatedObjectTypes : List.of();
        }

        public List<String> requiredPrimaryAttributesOrDefault() {
            return requiredPrimaryAttributes != null ? requiredPrimaryAttributes : List.of();
        }

        public Map<String, List<String>> requiredRelatedAttributesOrDefault() {
            return requiredRelatedAttributes != null ? requiredRelatedAttributes : Map.of();
        }

        public List<String> allowedRolesOrDefault() {
            return allowedRoles != null ? allowedRoles : List.of("*");
        }
    }

    @Builder
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ActionSchema(
            String name,
            String description,
            String domain,
            boolean requiresApproval,
            String approvalRole,
            List<String> allowedRoles,
            List<ActionParameterSchema> parameters,
            List<PreconditionSchema> preconditions
    ) {
        public boolean requiresApprovalOrDefault() {
            return Boolean.TRUE.equals(requiresApproval);
        }

        public List<String> allowedRolesOrDefault() {
            return (allowedRoles == null || allowedRoles.isEmpty()) ? List.of("*") : allowedRoles;
        }

        public List<ActionParameterSchema> parametersOrDefault() {
            return parameters != null ? parameters : List.of();
        }

        public List<PreconditionSchema> preConditionsOrDefault() {
            return preconditions != null ? preconditions : List.of();
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PreconditionSchema(
            String code,
            String expression,     // 通用条件表达式，如 related.Equipment.status == '故障停机'
            String errorMessage,
            Boolean blocking       // 默认 true：不满足则阻断执行
    ) {
        public boolean isBlockingOrDefault() {
            return blocking == null || blocking;
        }
    }
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ActionParameterSchema(
            String name,
            String type,           // STRING | INTEGER | NUMBER | BOOLEAN | LIST
            Boolean required,
            @JsonProperty("enum") List<String> enumValues,
            List<Object> allowedValues,
            Object defaultValue,
            String fromBasisPath   // 可选：从评估依据/上下文自动补全的路径，如 basis.targetCanonicalId
    ) {
        public boolean isRequiredOrDefault() {
            return required == null || required;
        }
    }
}
