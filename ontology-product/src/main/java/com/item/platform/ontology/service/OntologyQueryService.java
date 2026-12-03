package com.item.platform.ontology.service;

import com.item.platform.model.LogicalQueryFactResult;
import com.item.platform.model.LogicalQueryFactResult.*;
import com.item.platform.model.LogicalQuery;

import com.item.platform.ontology.repository.*;
import com.item.platform.model.OntologySchema;
import com.item.platform.model.OntologySchema.*;
import com.item.platform.request.UserRequest;
import com.item.platform.util.CollectionUtils;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.*;
import java.util.stream.Collectors;



@Slf4j
@Service
public class OntologyQueryService extends  Baseservice{
    @Autowired
    private OntologyRepository ontologyRepository;
    @Autowired
    private  OntologyGraphQueryService graphQueryService;

    public OntologySchema queryAvailableDefinitions(String domain, List<String> userRoles) {
        return ontologyRepository.queryAvailableDefinitions(domain,userRoles);
    }
    public FactSnapshot loadFactSnapshot(OntologySchema ontologySchema,List<String> userRoles) {
        return ontologyRepository.loadFactSnapshot(ontologySchema,userRoles);
    }

    /**
     * 校验逻辑查询请求 -> 解析关联与过滤 -> 组装主对象、关联对象与关系边
     */
    public List<LogicalQueryFactResult> validateAndAssemble(LogicalQuery query, UserRequest userRequest) {
        List<String> userRoles = userRequest.getPrincipal() != null && userRequest.getPrincipal().getRoles() != null
                ? userRequest.getPrincipal().getRoles()
                : Collections.emptyList();
        OntologySchema  ontologySchema= queryAvailableDefinitions(userRequest.getTaskContext().getDomain(),userRoles);
        validateQueryRequest(ontologySchema, query, userRoles.getFirst());
        Map<String, LinkSchema> linkDefMap = getLinkSchemaMap(ontologySchema);

        FactSnapshot factSnapshot = loadFactSnapshot(ontologySchema,userRoles);
        Map<String, Map<String, AssembledBusinessObject>> activeFactStore = factSnapshot.factStore();
        List<AssembledLinkRelation> activeVerifiedLinks = factSnapshot.verifiedLinks();

        String objectType = query.objectType();
        Map<String, AssembledBusinessObject>  businessObjects= activeFactStore.getOrDefault(objectType, Map.of());

        List<LogicalQueryFactResult> results = new ArrayList<>();
        //以指定类型的业务对象为起点通过边找相关的业务对象和边
        for (AssembledBusinessObject primaryBusinessObject : businessObjects.values()) {
            LogicalQueryFactResult result = graphQueryService.graphQuery(linkDefMap,query,primaryBusinessObject,factSnapshot);
            if(result != null){
                results.add(result);
            }
        }

        return results;
    }
    private Map<String, ObjectSchema>  getObjectSchemaMap(OntologySchema  ontologySchema){
        Map<String, ObjectSchema>  objectDefMap = CollectionUtils.safeList(ontologySchema.objects()).stream()
                .collect(Collectors.toMap(ObjectSchema::name, o -> o));
        return objectDefMap;
    }
    private Map<String, LinkSchema>  getLinkSchemaMap(OntologySchema  ontologySchema){
       return CollectionUtils.safeList(ontologySchema.links()).stream()
                .collect(Collectors.toMap(LinkSchema::name, l -> l));
    }

    /**
     * 1. 元模型与角色权限校验
     */
    private void validateQueryRequest(OntologySchema  ontologySchema,LogicalQuery query, String actorRole) {
        if (query == null || query.objectType() == null || query.objectType().isBlank()) {
            throw new IllegalArgumentException("逻辑查询缺少 objectType");
        }
        Map<String, ObjectSchema>  objectDefMap = getObjectSchemaMap(ontologySchema);
        ObjectSchema rootObj = objectDefMap.get(query.objectType());
        if (rootObj == null) {
            throw new IllegalArgumentException("本体中未定义的对象类型: " + query.objectType());
        }
        if (!hasRoleAccess(rootObj.allowedRoles(), actorRole)) {
            throw new SecurityException("角色 [" + actorRole + "] 无权查询对象: " + rootObj.name());
        }

        List<LogicalQuery.FilterCondition> allConds = new ArrayList<>();
        if (query.filter() != null) {
            if (query.filter().and() != null) allConds.addAll(query.filter().and());
            if (query.filter().or() != null) allConds.addAll(query.filter().or());
        }
        Map<String, LinkSchema> linkDefMap = getLinkSchemaMap(ontologySchema);
        for (LogicalQuery.FilterCondition cond : allConds) {
            if (!ALLOWED_OPERATORS.contains(cond.operator())) {
                throw new IllegalArgumentException("不支持的操作符: " + cond.operator());
            }

            ObjectSchema targetObj = rootObj;
            if (cond.link() != null && !cond.link().isBlank()) {
                LinkSchema linkDef = linkDefMap.get(cond.link());
                if (linkDef == null || !rootObj.name().equals(linkDef.from())) {
                    throw new IllegalArgumentException(
                            "对象 [" + rootObj.name() + "] 不存在有效出向 Link: " + cond.link()
                    );
                }
                targetObj = objectDefMap.get(linkDef.to());
            }
            String targetObjName = targetObj.name();
            PropertySchema propDef = targetObj.properties().stream()
                    .filter(p -> p.name().equals(cond.property()))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException(
                            "对象 [" + targetObjName + "] 不存在属性: " + cond.property()
                    ));

            if (!hasRoleAccess(propDef.allowedRoles(), actorRole)) {
                throw new SecurityException(
                        "角色 [" + actorRole + "] 无权访问属性: " + targetObj.name() + "." + propDef.name()
                );
            }

            if ("ENUM".equals(propDef.type()) && propDef.values() != null && cond.value() instanceof String strVal) {
                if (!propDef.values().contains(strVal)) {
                    throw new IllegalArgumentException(
                            "属性 [" + targetObj.name() + "." + propDef.name() + "] 的枚举值非法: " + strVal
                    );
                }
            }
        }

        if (query.include() != null) {
            for (String incLink : query.include()) {
                LinkSchema linkDef = linkDefMap.get(incLink);
                if (linkDef == null || !rootObj.name().equals(linkDef.from())) {
                    throw new IllegalArgumentException(
                            "include 中包含对象 [" + rootObj.name() + "] 不支持的 Link: " + incLink
                    );
                }
            }
        }
    }




}
