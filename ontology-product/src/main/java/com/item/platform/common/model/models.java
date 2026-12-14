package com.item.platform.common.model;

import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.*;

/** 本体运行时使用的领域对象、查询模型和动作模型集合。 */
public final class models {
  private models() {}

  /** 设备实例。 */
  public record Equipment(
      String equipmentId, String name, String status, String location, String productionLineId) {}

  /** 生产线实例。 */
  public record ProductionLine(String lineId, String name) {}

  /** 生产订单实例。 */
  public record ProductionOrder(
      String orderId,
      String productId,
      Instant plannedStartTime,
      String status,
      String equipmentId,
      int durationMinutes) {}

  /** 维修人员实例。 */
  public record MaintenanceEngineer(
      String engineerId, String name, boolean active, List<String> certifications) {}

  /** 维修工单实例。 */
  public record MaintenanceWorkOrder(
      String workOrderId,
      String status,
      String equipmentId,
      String productionOrderId,
      String assigneeId,
      String reason,
      String repairPlan,
      String eventId,
      Instant createdAt) {}

  /** MES 上报的设备故障事件。 */
  public record FaultEvent(
      @NotBlank String eventId,
      String eventType,
      String equipmentId,
      @NotNull Instant occurredAt,
      @NotNull Instant estimatedRecoveryTime,
      String source,
      @NotBlank String description
     ) {}


  /** 查询 DSL 的单个过滤条件。 */
  public record Condition(String link, String property, String operator, String value) {}

  /** 查询 DSL 的条件集合。 */
  public record Filter(List<Condition> and) {}

  /** 面向本体对象的逻辑查询请求。 */
  public record Query(String objectType, Filter filter, List<String> include) {}

  /** 受控 Action 的执行请求。 */
  public record ActionRequest(
      @NotBlank String action,
      @NotBlank String equipmentId,
      String productionOrderId,
      String assigneeId,
      String reason,
      String repairPlan,
      @NotNull Instant estimatedRecoveryTime,
      @NotBlank String eventId,
      @NotBlank String idempotencyKey) {}

  /** 用户提交的自然语言 Case 请求。 */
  public record CaseUnderstandRequest(@NotBlank String intent) {}

  /** LLM 生成的工作流节点。type 必须属于后端白名单。 */
  public record WorkflowNode(String id, String type, String equipmentId, List<String> dependsOn) {}

  /** LLM 生成的有向无环工作流。 */
  public record WorkflowDag(List<WorkflowNode> nodes) {}

  /** 用户确认后提交给 Orchestrator 执行的工作流请求。 */
  public record WorkflowExecutionRequest(
      String intent, WorkflowDag dag, @NotBlank String planId, boolean confirmed) {}

  public record WorkflowDraftRequest(@NotBlank String intent, @NotNull WorkflowDag dag) {}
  public record SaveWorkflowTemplateRequest(@NotBlank String name, @NotBlank String planId) {}
  public record WorkflowTemplate(String id, String name, String intent, WorkflowDag dag,
      Instant createdAt, String owner) {}

  /** 一条订单排产调整记录。 */
  public record Change(
      String orderId, Instant previousStart, Instant newStart, int durationMinutes) {}

  /** 规则计算产生的证据。 */
  public record Evidence(String rule, String orderId, boolean matched, Map<String, Object> facts) {}

  /** Action 执行审计记录。 */
  public record Audit(
      String id,
      String actor,
      String action,
      String idempotencyKey,
      Instant time,
      Object receipt) {}
}
