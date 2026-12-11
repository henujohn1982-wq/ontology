package com.item.platform.ontology.controller;

import com.item.platform.model.*;
import com.item.platform.model.ActionReceiptModel.*;
import com.item.platform.ontology.Agent.AgentActionOrchestratorService;
import com.item.platform.ontology.request.ActionExecuteRequest;
import com.item.platform.ontology.service.*;
import com.item.platform.request.UserRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/ontology/runtime")
public class OntologyExecuteController {
    @Autowired
    private OntologyContextService ontologyContextService;
    @Autowired
    private OntologyQueryService ontologyQueryService;
    @Autowired
    private OntologyActionExecutionService ontologyActionExecutionService;
    @Autowired
    private OntologyActionCallbackService ontologyActionCallbackService;
    @Autowired
    private AgentActionOrchestratorService agentActionOrchestratorService;

    /**
     * 用户意图查询
     */
    @PostMapping("/composite/query")
    public ResponseEntity<List<AgentActionOrchestratorService.AgentExecutionOutcome>> generateQuery(
            @RequestBody UserRequest request) {
        List<RuleEvaluationResult> ruleEvaluationResults = ontologyContextService.genericQuery(request);
        OntologySchema ontologySchema = ontologyQueryService.queryAvailableDefinitions(Baseservice.DEFAULT_DOMAIN, request.getPrincipal().getRoles());
        List<AgentActionOrchestratorService.AgentExecutionOutcome> results = agentActionOrchestratorService.recognizeAndExecute(ontologySchema,request,false,Map.of(),ruleEvaluationResults);
        return ResponseEntity.ok(results);
    }

    /**
     * 执行action
     * 运行时必须查询事实数据对请求参数和当前事实状态做严格的前置条件核验
     *
     * @param actionRequest
     * @return
     */
    @PostMapping("/action/execute")
    public ResponseEntity<ActionReceiptVerificationResult> executeWithBasis(@RequestBody ActionExecuteRequest actionRequest) {
        List<String> userRoles = List.of("PRODUCTION_SUPERVISOR");
        OntologySchema ontologySchema = ontologyQueryService.queryAvailableDefinitions(Baseservice.DEFAULT_DOMAIN, userRoles);
        ActionExecutionReceipt actionReceipt = ontologyActionExecutionService.executeAction(ontologySchema, actionRequest);
        ActionReceiptVerificationResult verifyResult = ontologyActionCallbackService.verifyReceipt(ontologySchema,actionReceipt);
        return ResponseEntity.ok(verifyResult);
    }

}
