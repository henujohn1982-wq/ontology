package com.example.ontology.manufacturing.controller;

import com.example.ontology.dto.logical.*;
import com.example.ontology.manufacturing.request.ActionExecuteRequest;
import com.example.ontology.manufacturing.service.*;
import com.example.ontology.model.FactModel;
import com.example.ontology.model.OntologySchema;
import com.example.ontology.model.RequestModel.*;
import com.example.ontology.model.ResultModel.*;
import com.example.ontology.request.UserRequest;
import com.example.ontology.service.orderproduct.*;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Collection;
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
    private OntologyQueryAndRuleService runtimeService;
    @Autowired
    private WorkOrderPrecheckService workOrderPrecheckService;
    @Autowired
    private  OutageImpactRuleService ruleService;
    @Autowired
    private  Step5WorkOrderActionExecutor step5Executor;
    @Autowired
    private  Step6ReceiptVerificationService step6Verifier;
    @Autowired
    private OntologyQueryAssemblyService assemblyService;
    private final Neo4jInstanceQueryExecutor queryExecutor;

    @Autowired
    private RuleEvaluationService ruleEvaluationService;
    @Autowired
    private OntologyActionExecutionService ontologyActionExecutionService;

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
     * 第二步：基于当前请求上下文获取可用本体定义，校验并执行模型生成的逻辑查询
     */
    @PostMapping("/execute")
    public ResponseEntity<LogicalQueryResult> executeLogicalQuery(
            @RequestParam String domain,
            @RequestBody LogicalQueryRequest logicalQuery) {

        // 实际生产中可从 SecurityContext 提取当前登录用户与角色
        UserRequest userRequest = new UserRequest();
        UserRequest.Principal principal = new UserRequest.Principal();
        principal.setRoles(java.util.List.of("PRODUCTION_SUPERVISOR"));
        userRequest.setPrincipal(principal);

        UserRequest.TaskContext taskContext = new UserRequest.TaskContext();
        taskContext.setDomain(domain);
        userRequest.setTaskContext(taskContext);

        OntologySchema availableDefinitions = ontologyContextService.queryAvailableDefinitions(userRequest);
        LogicalQueryResult result = queryExecutor.validateAndExecute(logicalQuery, availableDefinitions);
        return ResponseEntity.ok(result);
    }

    /**
     * 第三步：查询服务校验并组装业务对象
     * @param request
     * @return
     */
    @PostMapping("/query")
    public List<FactModel.EnrichedOrderResult> query(@RequestBody LogicalQuery request) {
        return runtimeService.executeLogicalQuery(request);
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
     * 第四步：按规则判断，查看所有订单的 EquipmentOutageImpact 规则,评估支撑事实和结论
     * @return
     */
    @PostMapping("/rules/equipment-outage-impact/evaluate")
    public Collection<FactModel.RuleEvaluationFact> evaluateRules() {
        return runtimeService.evaluateOutageImpactRules();
    }

    @PostMapping("/evaluate")
    public List<OrderImpactEvaluationResult> evaluateAll() {
        return ruleService.evaluateAllOrders();
    }

    /**
     * 第四步：按规则判断，查看所有订单的 EquipmentOutageImpact 规则,评估支撑事实和结论
     * 通过订单号查询根据事实和规则评估结论，找到可维修的人
     * @param orderId
     * @return
     */
    @PostMapping("/evaluate/{orderId}")
    public OrderImpactEvaluationResult evaluateOne(@PathVariable String orderId) {
        return ruleService.evaluateOrder(orderId);
    }

    @GetMapping("/evaluations/{orderId}")
    public ResponseEntity<FactModel.RuleEvaluationFact> getEvaluation(@PathVariable String orderId) {
        return ruleService.getSavedEvaluation(orderId)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/action/execute")
    public ActionExecutionReceipt executeWithBasis(@RequestBody ActionExecuteRequest actionRequest) {
        OntologySchema ontologySchema = ontologyQueryService.queryAvailableDefinitions(Baseservice.DEFAULT_DOMAIN,List.of("PRODUCTION_SUPERVISOR"));
        return ontologyActionExecutionService.executeFromEvaluationBasis(ontologySchema,actionRequest);
    }


    /**
     * 第五步：执行前重新核验 Action
     * 运行时必须查询事实数据对请求参数和当前事实状态做严格的前置条件核验
     * @param request
     * @return
     */
    @PostMapping("/precheck")
    public PrecheckResult precheck(@RequestBody CreateMaintenanceWorkOrderRequest request) {
        return workOrderPrecheckService.precheck(request);
    }

    /**
     * 第六步：读取真实回执并核验目标
     * @param request
     * @return
     */
    @PostMapping("/execute-and-verify")
    public TransitionResponse executeAndVerify(@RequestBody CreateMaintenanceWorkOrderRequest request) {
        ActionExecutionReceipt receipt = step5Executor.executeWithPrecheck(request);
        Step6VerificationReport report = step6Verifier.verifyReceipt(receipt);
        return new TransitionResponse(receipt, report);
    }

}
