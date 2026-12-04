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
            Map<String, Object> parameters,
            List<String> preconditions
    ) {}
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ActionParameterDef(
            String type,
            boolean required,
            @JsonProperty("enum") List<String> enumValues,
            String description
    ) {}
}
