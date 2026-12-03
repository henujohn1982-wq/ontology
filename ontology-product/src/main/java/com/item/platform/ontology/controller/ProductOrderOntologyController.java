package com.item.platform.ontology.controller;

import com.item.platform.dto.logical.*;
import com.item.platform.dto.logical.LogicalQuery;
import com.item.platform.dto.logical.LogicalQueryFactResult;
import com.item.platform.dto.logical.RuleEvaluationOutcome;
import com.item.platform.ontology.request.ActionExecuteRequest;
import com.item.platform.model.OntologySchema;
import com.item.platform.model.ResultModel.*;
import com.item.platform.ontology.service.*;
import com.item.platform.request.UserRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/ontology/runtime")
@RequiredArgsConstructor
public class ProductOrderOntologyController {
    @Autowired
    private OntologyContextService ontologyContextService;
    @Autowired
    private OntologyQueryService ontologyQueryService;
    @Autowired
    private OntologyQueryAssemblyService assemblyService;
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
        // 实际生产中可从 SecurityContext 提取当前登录用户与角色
        UserRequest userRequest = new UserRequest();
        UserRequest.Principal principal = new UserRequest.Principal();
        principal.setRoles(java.util.List.of("PRODUCTION_SUPERVISOR"));
        userRequest.setPrincipal(principal);

        UserRequest.TaskContext taskContext = new UserRequest.TaskContext();
        taskContext.setDomain("ManufacturingMaintenance");
        userRequest.setTaskContext(taskContext);
        return assemblyService.validateAndAssemble(query, userRequest);
    }
    /**
     * 第四步：按规则判断，并保留依据,结果中包括事实和结论
     * @param assembledResults
     * @return
     */
    @PostMapping("/evaluate-outage-impact")
    public List<RuleEvaluationOutcome> evaluate(@RequestBody List<LogicalQueryFactResult> assembledResults) {
        OntologySchema ontologySchema =ontologyQueryService.queryAvailableDefinitions(Baseservice.DEFAULT_DOMAIN,List.of("PRODUCTION_SUPERVISOR"));
        return ruleEvaluationService.evaluateAndRetain(ontologySchema,assembledResults);
    }
    /**
     * 用户意图查询
     */
    @PostMapping("/composite/query")
    public ResponseEntity<List<RuleEvaluationOutcome>> generateQuery(
            @RequestBody UserRequest request) {
        List<RuleEvaluationOutcome> result = ontologyContextService.intentAnalysis(request);
        return ResponseEntity.ok(result);
    }
    /**
     * 第五步：执行action
     * 运行时必须查询事实数据对请求参数和当前事实状态做严格的前置条件核验
     * @param actionRequest
     * @return
     */
    @PostMapping("/action/execute")
    public ActionReceiptVerificationResult executeWithBasis(@RequestBody ActionExecuteRequest actionRequest) {
        OntologySchema ontologySchema = ontologyQueryService.queryAvailableDefinitions(Baseservice.DEFAULT_DOMAIN,List.of("PRODUCTION_SUPERVISOR"));
        ActionExecutionReceipt receipt =  ontologyActionExecutionService.executeFromEvaluationBasis(ontologySchema,actionRequest);
        ActionReceiptVerificationResult verifyResult = ontologyActionCallbackService.verifyReceipt(receipt);
        return verifyResult;
    }
    /**
     * 第六步：读取真实回执并核验目标
     * @param receipt
     * @return
     */
    @PostMapping("/action/callback")
    public ActionReceiptVerificationResult executeAndVerify(@RequestBody   ActionExecutionReceipt receipt) {
        ActionReceiptVerificationResult verifyResult = ontologyActionCallbackService.verifyReceipt(receipt);
        return verifyResult;
    }

}
