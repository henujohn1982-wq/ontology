package com.item.platform.ontology.controller;

import com.item.platform.model.*;
import com.item.platform.ontology.request.ActionExecuteRequest;
import com.item.platform.ontology.service.*;
import com.item.platform.request.UserRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 本体分步骤执行
 */
@RestController
@RequestMapping("/api/v1/ontology")
public class OntologyStepExecuteController {
    @Autowired
    private OntologyContextService ontologyContextService;
    @Autowired
    private OntologyQueryService ontologyQueryService;
    @Autowired
    private RuleEvaluationService ruleEvaluationService;
    @Autowired
    private OntologyActionExecutionService ontologyActionExecutionService;
    @Autowired
    private OntologyActionCallbackService ontologyActionCallbackService;

    /**
     * 第一步：Agent 编排层调用此接口获取当前用户与任务可用的业务定义
     */
    @PostMapping("/definitions/discover")
    public ResponseEntity<OntologySchema> discoverDefinitions(
            @RequestBody UserRequest userRequest) {
        OntologySchema response = ontologyContextService.queryAvailableDefinitions(userRequest);
        return ResponseEntity.ok(response);
    }



    /**
     * 第二步：将用户的生产订单查询意图转换为标准 logical-query JSON。
     */
    @PostMapping("/logical-query")
    public ResponseEntity<LogicalQuery> generateLogicalQuery(
            @RequestBody UserRequest request) {
        LogicalQuery queryRequest = ontologyContextService.generateLogicalQuery(request);
        return ResponseEntity.ok(queryRequest);
    }

    /**
     * 第三步：基于业务查询意图校验并执行模型生成的逻辑查询
     */
    @PostMapping("/assemble")
    public List<LogicalQueryFactResult> assemble(@RequestBody LogicalQuery query) {
        List<String> userRoles = List.of("PRODUCTION_SUPERVISOR");
        OntologySchema ontologySchema = ontologyQueryService.queryAvailableDefinitions(Baseservice.DEFAULT_DOMAIN, List.of("PRODUCTION_SUPERVISOR"));
        return ontologyQueryService.graphQuery(ontologySchema,query, userRoles);
    }
    /**
     * 第四步：按规则判断，并保留依据,结果中包括事实和结论
     * @param assembledResults
     * @return
     */
    @PostMapping("/evaluate-outage-impact")
    public List<RuleEvaluationResult> evaluate(@RequestBody List<LogicalQueryFactResult> assembledResults) {
        OntologySchema ontologySchema =ontologyQueryService.queryAvailableDefinitions(Baseservice.DEFAULT_DOMAIN,List.of("PRODUCTION_SUPERVISOR"));
        return ruleEvaluationService.excuteRuleEvaluate(ontologySchema,assembledResults);
    }
    /**
     * 第五步：执行action
     * 运行时必须查询事实数据对请求参数和当前事实状态做严格的前置条件核验
     * @param actionRequest
     * @return
     */
    @PostMapping("/action/execute")
    public ActionReceiptModel.ActionReceiptVerificationResult executeWithBasis(@RequestBody ActionExecuteRequest actionRequest) {
        List<String> userRoles = List.of("PRODUCTION_SUPERVISOR");
        OntologySchema ontologySchema = ontologyQueryService.queryAvailableDefinitions(Baseservice.DEFAULT_DOMAIN,userRoles);
        ActionReceiptModel.ActionExecutionReceipt receipt =  ontologyActionExecutionService.executeFromEvaluationBasis(ontologySchema,userRoles,actionRequest);
        ActionReceiptModel.ActionReceiptVerificationResult verifyResult = ontologyActionCallbackService.verifyReceipt(ontologySchema,userRoles,receipt);
        return verifyResult;
    }
    /**
     * 第六步：读取真实回执并核验目标
     * @param receipt
     * @return
     */
    @PostMapping("/action/callback")
    public ActionReceiptModel.ActionReceiptVerificationResult executeAndVerify(@RequestBody ActionReceiptModel.ActionExecutionReceipt receipt) {
        List<String> userRoles = List.of("PRODUCTION_SUPERVISOR");
        OntologySchema ontologySchema = ontologyQueryService.queryAvailableDefinitions(Baseservice.DEFAULT_DOMAIN,userRoles);
        ActionReceiptModel.ActionReceiptVerificationResult verifyResult = ontologyActionCallbackService.verifyReceipt(ontologySchema,userRoles,receipt);
        return verifyResult;
    }
}
