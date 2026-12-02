package com.example.ontology;

import com.example.ontology.Model.*;
import com.example.ontology.service.common.OrderService;
import com.example.ontology.service.common.RuntimeService;
import com.example.ontology.service.common.WorkflowTemplateService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.web.bind.annotation.*;

@Tag(name = "工作流")
@RestController
@RequestMapping("/api")
public class WorkflowController {
  private final RuntimeService runtime;
  private final WorkflowTemplateService templates;
  private final OrderService orderService;

  /** 注入工作流运行时和模板服务。 */
  public WorkflowController(RuntimeService runtime, WorkflowTemplateService templates,OrderService orderService) {
    this.runtime = runtime;
    this.templates = templates;
    this.orderService = orderService;
  }

  @Operation(summary = "创建工作流草稿")
  @PostMapping("/workflows/draft")
  public Object createdDraft(@RequestHeader("X-Actor-Id") String actor, @Valid @RequestBody CaseUnderstandRequest request) {
    return runtime.createWorkflow(actor, request.intent());
  }

  @Operation(summary = "预览工作流草稿")
  @PostMapping("/workflows/preview")
  public Object previewDraft(@RequestHeader("X-Actor-Id") String actor, @Valid @RequestBody WorkflowDraftRequest request) {
    return runtime.previewWorkflow(actor, request.dag(),request.intent());
  }

  @Operation(summary = "列出工作流模板")
  @GetMapping("/workflows/templates")
  public List<WorkflowTemplate> list(@RequestHeader("X-Actor-Id") String actor) {
    return templates.list(actor);
  }

  @Operation(summary = "保存工作流模板")
  @PostMapping("/workflows/templates")
  public WorkflowTemplate save(@RequestHeader("X-Actor-Id") String actor, @Valid @RequestBody SaveWorkflowTemplateRequest request) {
    return templates.save(actor, request.name(), runtime.templateDraft(actor, request.planId()));
  }

  @Operation(summary = "从模板生成工作流预览")
  @PostMapping("/workflows/templates/{id}/run")
  public Object runWorkflow(@RequestHeader("X-Actor-Id") String actor, @PathVariable String id) {
    var template = templates.get(actor, id);
    return runtime.previewWorkflow(actor, template.dag(), template.intent());
  }

  @Operation(summary = "用户确认后由 Orchestrator 执行 DAG")
  @PostMapping("/case/execute")
  public Object confirmWorkflowExecute(@RequestHeader("X-Actor-Id") String actor,
      @Valid @RequestBody WorkflowExecutionRequest request) {
    return runtime.confirmWorkflowExecute(actor, request);
  }

  @Operation(summary = "取消待执行的工作流计划")
  @DeleteMapping("/case/plans/{planId}")
  public Object cancelWorkflowExecute(@RequestHeader("X-Actor-Id") String actor, @PathVariable String planId) {
    return runtime.cancelWorkflowExecute(actor, planId);
  }
}
