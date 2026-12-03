package com.example.ontology.manufacturing.service;


import com.example.ontology.dto.logical.LogicalQuery;
import com.example.ontology.dto.logical.LogicalQueryFactResult;
import com.example.ontology.dto.logical.RuleEvaluationOutcome;
import com.example.ontology.manufacturing.repository.MemoryOntologyRepository;
import com.example.ontology.model.OntologySchema;
import com.example.ontology.request.UserRequest;
import com.example.ontology.util.JsonUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.Collections;
import java.util.List;

@Service
@Slf4j
@RequiredArgsConstructor
public class OntologyContextService {

    @Autowired
    private MemoryOntologyRepository memoryOntologyRepository;
    @Autowired
    private OntologyQueryService ontologyQueryService;
    @Autowired
    private OntologyLLMQueryService intentQueryervice;
    @Autowired
    private OntologyQueryAssemblyService assemblyService;
    @Autowired
    private RuleEvaluationService ruleEvaluationService;


    /**
     * 基于内存注册表组装当前请求可用的本体定义。
     * 保留该方法用于不依赖 Neo4j 的本地定义装配场景。
     */
    public OntologySchema queryAvailableDefinitionsByMemory(UserRequest userRequest)  {
        String targetDomain = userRequest.getTaskContext().getDomain();
        List<String> userRoles = userRequest.getPrincipal() != null && userRequest.getPrincipal().getRoles() != null
                ? userRequest.getPrincipal().getRoles()
                : Collections.emptyList();
        try {
            return memoryOntologyRepository.loadOntologySchema(targetDomain,userRoles);
        } catch (IOException e) {
           log.error(e.getMessage(),e);
        }
        return null;
    }

    public OntologySchema queryAvailableDefinitions(UserRequest request) {
        return queryAvailableDefinitionsByDataBase(request);
    }

    /**
     * 从 Neo4j 查询当前请求可用的本体定义。
     */
    public OntologySchema queryAvailableDefinitionsByDataBase(UserRequest request) {
        String domain = request.getTaskContext().getDomain();
        List<String> roles = (request.getPrincipal() != null && request.getPrincipal().getRoles() != null)
                ? request.getPrincipal().getRoles()
                : Collections.emptyList();
        return ontologyQueryService.queryAvailableDefinitions(domain,roles);
    }

    /**
     * 自然语言生成业务表达意图
     * @param userRequest
     * @return
     */
    public LogicalQuery generateLogicalQuery(UserRequest userRequest){
        String domain = userRequest.getTaskContext().getDomain();
        List<String> roles = (userRequest.getPrincipal() != null && userRequest.getPrincipal().getRoles() != null)
                ? userRequest.getPrincipal().getRoles()
                : Collections.emptyList();
        String userQuery = userRequest.getTaskContext().getUserQuery();
        OntologySchema ontologySchema = ontologyQueryService.queryAvailableDefinitions(domain,roles);
        LogicalQuery query = intentQueryervice.generateLogicalQuery(ontologySchema,roles,userQuery);
        return query;
    }
    /**
     * 用户意图理解
     * @param userRequest
     * @return
     */
    public List<RuleEvaluationOutcome>  intentAnalysis(UserRequest userRequest){
        String domain = userRequest.getTaskContext().getDomain();
        List<String> roles = (userRequest.getPrincipal() != null && userRequest.getPrincipal().getRoles() != null)
                ? userRequest.getPrincipal().getRoles()
                : Collections.emptyList();
        String userQuery = userRequest.getTaskContext().getUserQuery();
        OntologySchema ontologySchema = ontologyQueryService.queryAvailableDefinitions(domain,roles);
        LogicalQuery query = intentQueryervice.generateLogicalQuery(ontologySchema,roles,userQuery);
        log.info("LogicalQuery :{}", JsonUtils.toJson(query));
        List<LogicalQueryFactResult>  assembledResults=  assemblyService.validateAndAssemble(query, userRequest);
        return ruleEvaluationService.evaluateAndRetain(ontologySchema,assembledResults);
    }
}
