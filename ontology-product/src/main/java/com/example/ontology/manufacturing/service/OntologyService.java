package com.example.ontology.manufacturing.service;
import com.example.ontology.model.OntologySchema;
import com.example.ontology.model.OntologySchema.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Repository;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;


public class OntologyService extends  Baseservice {
    private final ObjectMapper objectMapper = new ObjectMapper();

    private OntologySchema ontology;
    private Map<String, ObjectSchema> objectByName = Map.of();
    private Map<String, LinkSchema> linkByName = Map.of();
    private Map<String, RuleSchema> ruleById = Map.of();
    private Map<String, ActionSchema> actionByName = Map.of();

    @PostConstruct
    public void loadAndIndex() throws IOException {
        try (InputStream in = new ClassPathResource("ontology/ontology-manufacturing.json").getInputStream()) {
            this.ontology = objectMapper.readValue(in, OntologySchema.class);
        }
        validateOntology(this.ontology);

        this.objectByName = safeList(ontology.objects()).stream()
                .collect(Collectors.toUnmodifiableMap(ObjectSchema::name, o -> o));

        this.linkByName = safeList(ontology.links()).stream()
                .collect(Collectors.toUnmodifiableMap(LinkSchema::name, l -> l));

        this.ruleById = safeList(ontology.rules()).stream()
                .collect(Collectors.toUnmodifiableMap(RuleSchema::ruleId, r -> r));

        this.actionByName = safeList(ontology.actions()).stream()
                .collect(Collectors.toUnmodifiableMap(ActionSchema::name, a -> a));
    }

    public OntologySchema getOntology() {
        return ontology;
    }

    public String getDomain() {
        return ontology.domain();
    }

    public String getOntologyVersion() {
        return ontology.ontologyVersion();
    }

    public Optional<ObjectSchema> findObject(String objectName) {
        return Optional.ofNullable(objectByName.get(objectName));
    }

    public Optional<PropertySchema> findProperty(String objectName, String propertyName) {
        return findObject(objectName).flatMap(obj ->
                safeList(obj.properties()).stream()
                        .filter(p -> p.name().equals(propertyName))
                        .findFirst()
        );
    }

    public Optional<LinkSchema> findLink(String linkName) {
        return Optional.ofNullable(linkByName.get(linkName));
    }

    public List<LinkSchema> getOutgoingLinks(String fromObjectName) {
        return safeList(ontology.links()).stream()
                .filter(l -> l.from().equals(fromObjectName))
                .toList();
    }

    public List<LinkSchema> getIncomingLinks(String toObjectName) {
        return safeList(ontology.links()).stream()
                .filter(l -> l.to().equals(toObjectName))
                .toList();
    }

    public Optional<RuleSchema> findRule(String ruleId) {
        return Optional.ofNullable(ruleById.get(ruleId));
    }

    public List<RuleSchema> getRules() {
        return safeList(ontology.rules());
    }

    public Optional<ActionSchema> findAction(String actionName) {
        return Optional.ofNullable(actionByName.get(actionName));
    }

    public List<ActionSchema> getActions() {
        return safeList(ontology.actions());
    }

    /**
     * 按角色裁剪可用对象、属性、关系与 Action
     */
    public OntologySchema filterByRole(String role) {
        List<ObjectSchema> allowedObjects = safeList(ontology.objects()).stream()
                .filter(obj -> hasRoleAccess(obj.allowedRoles(), role))
                .map(obj -> {
                    List<PropertySchema> allowedProps = safeList(obj.properties()).stream()
                            .filter(prop -> hasRoleAccess(prop.allowedRoles(), role))
                            .toList();
                    return new ObjectSchema(
                            obj.name(),
                            obj.description(),
                            obj.domain(),
                            obj.primaryKey(),
                            allowedProps,
                            obj.allowedRoles()
                    );
                })
                .filter(obj -> !obj.properties().isEmpty())
                .toList();

        Set<String> visibleObjectNames = allowedObjects.stream()
                .map(ObjectSchema::name)
                .collect(Collectors.toSet());

        List<LinkSchema> allowedLinks = safeList(ontology.links()).stream()
                .filter(link -> visibleObjectNames.contains(link.from()) && visibleObjectNames.contains(link.to()))
                .toList();

        List<ActionSchema> allowedActions = safeList(ontology.actions()).stream()
                .filter(action -> hasRoleAccess(action.allowedRoles(), role))
                .toList();

        return new OntologySchema(
                ontology.ontologyVersion(),
                ontology.domain(),
                allowedObjects,
                allowedLinks,
                safeList(ontology.rules()),
                allowedActions
        );
    }
    private void validateOntology(OntologySchema target) {
        if (target == null || target.domain() == null || target.domain().isBlank()) {
            throw new IllegalStateException("本体 domain 不能为空");
        }
        if (target.ontologyVersion() == null || !target.ontologyVersion().matches("^v\\d+\\.\\d+\\.\\d+$")) {
            throw new IllegalStateException("本体版本号格式非法: " + target.ontologyVersion());
        }

        List<ObjectSchema> objs = safeList(target.objects());
        if (objs.isEmpty()) {
            throw new IllegalStateException("本体 objects 至少需要包含一个对象");
        }

        Set<String> objNames = new HashSet<>();
        for (ObjectSchema obj : objs) {
            if (obj.name() == null || obj.name().isBlank()) {
                throw new IllegalStateException("存在名称为空的 Object");
            }
            if (!objNames.add(obj.name())) {
                throw new IllegalStateException("重复的 Object 名称: " + obj.name());
            }
            boolean pkExists = safeList(obj.properties()).stream()
                    .anyMatch(p -> p.name().equals(obj.primaryKey()));
            if (!pkExists) {
                throw new IllegalStateException(
                        "对象 [" + obj.name() + "] 的主键 [" + obj.primaryKey() + "] 未在 properties 中定义"
                );
            }
        }

        for (LinkSchema link : safeList(target.links())) {
            if (!objNames.contains(link.from()) || !objNames.contains(link.to())) {
                throw new IllegalStateException(
                        "Link [" + link.name() + "] 引用了未定义的对象: " + link.from() + " -> " + link.to()
                );
            }
        }

        for (ActionSchema action : safeList(target.actions())) {
            if (action.parameters() == null || action.parameters().isEmpty()) {
                throw new IllegalStateException("Action [" + action.name() + "] 缺少 parameters 定义");
            }
            if (action.preconditions() == null || action.preconditions().isEmpty()) {
                throw new IllegalStateException("Action [" + action.name() + "] 缺少 preconditions 定义");
            }
        }
    }

    private static <T> List<T> safeList(List<T> list) {
        return list == null ? List.of() : list;
    }
}
