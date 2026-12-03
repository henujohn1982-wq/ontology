package com.item.platform.ontology.service;


import com.item.platform.model.LogicalQuery;
import com.item.platform.model.LogicalQueryFactResult;
import com.item.platform.model.RuleEvaluationOutcome;
import com.item.platform.ontology.repository.MemoryOntologyRepository;
import com.item.platform.model.OntologySchema;
import com.item.platform.request.UserRequest;
import com.item.platform.util.JsonUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.Collections;
import java.util.List;

@Service
@Slf4j
public class OntologyContextService {
    @Autowired
    private OntologyQueryService ontologyQueryService;
    @Autowired
    private OntologyLLMQueryService llmQueryervice;
    @Autowired
    private RuleEvaluationService ruleEvaluationService;

    public OntologySchema queryAvailableDefinitions(UserRequest request) {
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
        LogicalQuery query = llmQueryervice.generateLogicalQuery(ontologySchema,roles,userQuery);
        return query;
    }
    /**
     * 用户意图理解
     * @param userRequest
     * @return
     */
    public List<RuleEvaluationOutcome>  intentQuery(UserRequest userRequest){
        String domain = userRequest.getTaskContext().getDomain();
        List<String> roles = (userRequest.getPrincipal() != null && userRequest.getPrincipal().getRoles() != null)
                ? userRequest.getPrincipal().getRoles()
                : Collections.emptyList();
        String userQuery = userRequest.getTaskContext().getUserQuery();
        OntologySchema ontologySchema = ontologyQueryService.queryAvailableDefinitions(domain,roles);
        LogicalQuery logicalQuery = llmQueryervice.generateLogicalQuery(ontologySchema,roles,userQuery);
        log.info("LogicalQuery :{}", JsonUtils.toJson(logicalQuery));
        List<LogicalQueryFactResult>  assembledResults=  ontologyQueryService.graphQuery(ontologySchema,logicalQuery,roles );
        return ruleEvaluationService.evaluateAndRetain(ontologySchema,assembledResults);
    }
}
