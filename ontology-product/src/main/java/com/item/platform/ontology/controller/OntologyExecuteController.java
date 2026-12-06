package com.item.platform.ontology.controller;

import com.item.platform.model.*;
import com.item.platform.ontology.request.ActionExecuteRequest;
import com.item.platform.ontology.service.*;
import com.item.platform.request.UserRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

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

    /**
     * 用户意图查询
     */
    @PostMapping("/composite/query")
    public ResponseEntity<List<GenericRuleEvaluationOutcome>> generateQuery(
            @RequestBody UserRequest request) {
//        List<RuleEvaluationResult> result = ontologyContextService.intentQuery(request);
        List<GenericRuleEvaluationOutcome> result = ontologyContextService.genericQuery(request);
        return ResponseEntity.ok(result);
    }

    /**
     * 执行action
     * 运行时必须查询事实数据对请求参数和当前事实状态做严格的前置条件核验
     *
     * @param actionRequest
     * @return
     */
    @PostMapping("/action/execute")
    public ActionReceipt.ActionReceiptVerificationResult executeWithBasis(@RequestBody ActionExecuteRequest actionRequest) {
        List<String> userRoles = List.of("PRODUCTION_SUPERVISOR");
        OntologySchema ontologySchema = ontologyQueryService.queryAvailableDefinitions(Baseservice.DEFAULT_DOMAIN, userRoles);
        ontologyActionExecutionService.executeFromEvaluationBasis(ontologySchema,userRoles, actionRequest);
        ActionReceipt.ActionExecutionReceipt receipt = ontologyActionExecutionService.executeFromEvaluationBasis(ontologySchema, userRoles,actionRequest);
        ActionReceipt.ActionReceiptVerificationResult verifyResult = ontologyActionCallbackService.verifyReceipt(ontologySchema,userRoles,receipt);
        return null;
    }

}
