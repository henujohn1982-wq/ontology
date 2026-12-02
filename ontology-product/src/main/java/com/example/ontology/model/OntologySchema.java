package com.example.ontology.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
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
            String from,
            String to,
            String domain,
            String cardinality,
            String description
    ) {}

    @Builder
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RuleSchema(
            String ruleId,
            String version,
            String domain,
            String description
    ) {}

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
