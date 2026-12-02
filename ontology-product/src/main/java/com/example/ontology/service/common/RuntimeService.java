package com.example.ontology.service.common;

import static com.example.ontology.Model.*;

import com.example.ontology.util.JsonUtils;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** 执行 MES、排产和维修动作，并管理待确认工作流。 */
@Service
@Slf4j
public class RuntimeService {
  private final Map<String, ActionRequest> requests = new HashMap<>();
  private final Map<String, Object> receipts = new HashMap<>();
  private final List<Audit> audit = new ArrayList<>();
  private final LLMService llmService;
  private final AuthorizeService authorizeService;
  private final PlanAgent planAgent;
  private final DAGValidateService dagValidateService;
  private final DataSourceService data;
  private final Object lock = new Object();
  private final OrderService orderService;
  private final OntologyCaseSource caseSource;
  private final Map<String, PendingCase> pendingCases = new LinkedHashMap<>();

  private static class PendingCase {
    final String actor;
    final String intent;
    final WorkflowDag dag;
    final FaultEvent event;
    final List<ActionRequest> actions;
    final Instant expiresAt = Instant.now().plusSeconds(1800);
    Map<String, Object> result;

    /** 保存确认执行所需的参数，避免保留完整的示例文件。 */
    PendingCase(String actor, String intent, WorkflowDag dag,
        FaultEvent event, List<ActionRequest> actions) {
      this.actor = actor;
      this.intent = intent;
      this.dag = dag;
      this.event = event;
      this.actions = actions;
    }
  }

  /** 创建运行时服务，业务数据在请求期间按需查询。 */
  public RuntimeService(LLMService llmService, AuthorizeService authorizeService,
      DAGValidateService dagValidateService, PlanAgent planAgent, DataSourceService data,
      OrderService orderService, OntologyCaseSource caseSource) {
    this.llmService = llmService;
    this.authorizeService = authorizeService;
    this.dagValidateService = dagValidateService;
    this.planAgent = planAgent;
    this.data = data;
    this.orderService = orderService;
    this.caseSource = caseSource;
  }

  /** 按设备 ID 获取设备，不存在时返回 404 业务错误。 */
  private Equipment device(String id) {
    return requireDevice(data.equipment(id));
  }

  /** 保持设备查询与关联查询的缺失对象处理一致。 */
  private Equipment requireDevice(Equipment equipment) {
    authorizeService.require(equipment != null, HttpStatus.NOT_FOUND, "设备不存在");
    return equipment;
  }

  /** 为当前请求关联设备和订单、故障事件，避免逐条查询设备。 */
  private Map<String, Equipment> equipmentById(List<Equipment> equipment) {
    var byId = new HashMap<String, Equipment>();
    equipment.forEach(device -> byId.put(device.equipmentId(), device));
    return byId;
  }

  /** 接收 MES 故障事件并将设备状态更新为故障停机。 */
  public Object receive(String actor, FaultEvent event) {
    synchronized (lock) {
      return data.write(() -> receiveInTransaction(actor, event));
    }
  }

  /** 校验事件并保存到当前数据库事务。 */
  private Object receiveInTransaction(String actor, FaultEvent event) {
    authorizeService.require("mes-demo".equals(actor), HttpStatus.FORBIDDEN, "需要 MES 接入身份");
    var e = device(event.equipmentId());
    authorizeService.require(
        event.estimatedRecoveryTime().isAfter(event.occurredAt()),
        HttpStatus.BAD_REQUEST,
        "预计恢复时间必须晚于故障时间");
    var existing = data.event(event.eventId());
    if (existing != null) {
      authorizeService.require(existing.equals(event), HttpStatus.CONFLICT, "事件编号重复但载荷不同");
      return existing;
    }
    authorizeService.require(data.eventsFor(e.equipmentId()).isEmpty(),
        HttpStatus.CONFLICT, "设备已有未关闭故障，本演示不支持并行故障");
    data.recordFault(event);
    return event;
  }

  /** 返回当前授权产线的设备、订单、人员、维修工单和故障事件快照。 */
  public Object snapshot(String actor) {
    synchronized (lock) {
      var equipment = data.equipment();
      var byId = equipmentById(equipment);
      return Map.of(
          "equipment",
          equipment.stream().filter(e -> e.productionLineId().equals("L03")).toList(),
          "productionOrders",
          data.orders().stream()
              .filter(o -> requireDevice(byId.get(o.equipmentId())).productionLineId().equals("L03"))
              .toList(),
          "productionLines",
          equipment.stream()
              .map(Equipment::productionLineId)
              .distinct()
              .map(id -> new ProductionLine(id, id))
              .toList(),
          "maintenanceEngineers",
          data.engineers(),
          "maintenanceWorkOrders",
          data.workOrders(null).stream()
              .filter(w -> byId.containsKey(w.equipmentId())
                  && "L03".equals(byId.get(w.equipmentId()).productionLineId()))
              .toList(),
          "events",
          data.events().stream()
              .filter(e -> requireDevice(byId.get(e.equipmentId())).productionLineId().equals("L03"))
              .toList());
    }
  }

  /** 校验并执行本体查询 DSL。 */
  public Object query(String actor, Query q) {
    synchronized (lock) {
      authorizeService.require(
          "ProductionOrder".equals(q.objectType()) && q.filter() != null && q.filter().and() != null,
          HttpStatus.BAD_REQUEST,
          "只支持 ProductionOrder 与 filter.and");
      authorizeService.require(
          q.include() == null || Set.of("equipment", "productionLine").containsAll(q.include()),
          HttpStatus.BAD_REQUEST,
          "未知 include 关系");
      for (var c : q.filter().and())
        authorizeService.require(
            c != null
                && Set.of("eq", "neq").contains(c.operator() == null ? "" : c.operator())
                && ((c.link() == null
                        && Set.of("status", "orderId")
                            .contains(c.property() == null ? "" : c.property()))
                    || ("equipment".equals(c.link())
                        && Set.of("status", "equipmentId")
                            .contains(c.property() == null ? "" : c.property()))),
            HttpStatus.BAD_REQUEST,
            "不允许的 DSL 属性、关系或操作符");
      var byId = equipmentById(data.equipment());
      return data.orders().stream()
          .map(order -> queryRow(q, order, requireDevice(byId.get(order.equipmentId()))))
          .filter(Objects::nonNull)
          .toList();
    }
  }

  /** 应用已校验的查询条件，并展开请求指定的关联。 */
  private Map<String, Object> queryRow(Query query, ProductionOrder order, Equipment equipment) {
    if (!"L03".equals(equipment.productionLineId())) return null;
    for (var condition : query.filter().and()) {
      String value = condition.link() == null
          ? ("status".equals(condition.property()) ? order.status() : order.orderId())
          : ("status".equals(condition.property()) ? equipment.status() : equipment.equipmentId());
      if ("eq".equals(condition.operator()) != Objects.equals(value, condition.value())) return null;
    }
    var row = new LinkedHashMap<String, Object>();
    row.put("object", order);
    if (query.include() != null && query.include().contains("equipment")) {
      row.put("equipment", equipment);
    }
    if (query.include() != null && query.include().contains("productionLine")) {
      String lineId = equipment.productionLineId();
      row.put("productionLine", new ProductionLine(lineId, lineId));
    }
    return row;
  }

  /** 校验幂等键、权限和领域约束后，原子执行排产或维修 Action 并记录审计。 */
  public Object execute(String actor, ActionRequest r) {
    synchronized (lock) {
      return writeActions(() -> executeInTransaction(actor, r));
    }
  }

  /** 在当前事务中校验并执行业务 Action。 */
  private Object executeInTransaction(String actor, ActionRequest r) {
    var e = device(r.equipmentId());
    authorizeService.scope(actor, e);
    authorizeService.require(
        Set.of("AdjustProductionPlan", "CreateMaintenanceWorkOrder", "ResolveEquipmentFailure")
            .contains(r.action()),
        HttpStatus.BAD_REQUEST,
        "未知 Action");
    String key = actor + ":" + r.idempotencyKey();
    if (requests.containsKey(key)) {
      authorizeService.require(requests.get(key).equals(r), HttpStatus.CONFLICT, "幂等键已被不同参数使用");
      return receipts.get(key);
    }
    authorizeService.require(e.status().equals("故障停机"), HttpStatus.CONFLICT, "设备最新状态不再是故障停机");
    var event = data.event(r.eventId());
    authorizeService.require(
        event != null && event.equipmentId().equals(r.equipmentId()),
        HttpStatus.CONFLICT,
        "事件与设备不匹配");
    authorizeService.require(
        r.estimatedRecoveryTime().equals(event.estimatedRecoveryTime()),
        HttpStatus.CONFLICT,
        "恢复时间与 MES 事件不一致");
    authorizeService.require(!orderService.impacted(e.equipmentId()).isEmpty(), HttpStatus.CONFLICT, "不存在受影响未完成订单");
    boolean repair = !r.action().equals("AdjustProductionPlan");
    if (repair) {
      var o = data.order(r.productionOrderId());
      authorizeService.require(
          o != null && o.equipmentId().equals(e.equipmentId()) && !o.status().equals("已完成"),
          HttpStatus.CONFLICT,
          "工单必须关联该设备的未完成订单");
      var engineer = data.engineer(r.assigneeId());
      authorizeService.require(
          engineer != null
              && engineer.active()
              && engineer.certifications().contains(e.equipmentId()),
          HttpStatus.CONFLICT,
          "维修人员不在岗或无设备维修资质");
      authorizeService.require(
          r.reason() != null
              && !r.reason().isBlank()
              && r.repairPlan() != null
              && !r.repairPlan().isBlank(),
          HttpStatus.BAD_REQUEST,
          "必须提交报修原因和方案");
      authorizeService.require(
          data.workOrders(r.eventId()).isEmpty(),
          HttpStatus.CONFLICT,
          "该故障事件已有维修工单");
    }
    // All failure-prone preconditions are checked before either domain is mutated.
    var changes =
        r.action().equals("CreateMaintenanceWorkOrder")
            ? List.<Change>of()
            : orderService.plan(e.equipmentId(), r.estimatedRecoveryTime());
    changes.forEach(data::reschedule);
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("action", r.action());
    result.put("planChanges", changes);
    result.put("status", "已执行");
    if (repair) {
      String id = data.nextWorkOrderId();
      var w =
          new MaintenanceWorkOrder(
              id,
              "已创建",
              e.equipmentId(),
              r.productionOrderId(),
              r.assigneeId(),
              r.reason(),
              r.repairPlan(),
              r.eventId(),
              Instant.now());
      data.createWorkOrder(w);
      result.put("workOrder", w);
    }
    result.put("equipmentStatus", e.status());
    requests.put(key, r);
    receipts.put(key, result);
    audit.add(
        new Audit(
            "A" + (audit.size() + 1),
            actor,
            r.action(),
            r.idempotencyKey(),
            Instant.now(),
            result));
    return result;
  }

  /** 创建工作流只分析自然语言，不执行 DAG 或业务动作。 */
  public Object createWorkflow(String actor, String intent) {
    synchronized (lock) {
      authorizeService.authorize(actor);
      WorkflowDag dag = planAgent.planWorkflow(intent);
      validateWorkflow(dag);
      return Map.of("intent", intent, "dag", dag, "status", "工作流已创建");
    }
  }

  /** 读取当前业务数据并模拟执行 DAG，生成需要人工确认的计划。 */
  public Map<String, Object> previewWorkflow(String actor, WorkflowDag dag,String userQuery) {
    authorizeService.authorize(actor);
    validateWorkflow(dag);

    var definition = caseSource.readE018();
    var event = definition.event();
    authorizeService.scope(actor, device(event.equipmentId()));
    var actions = definition.actions();
    List<ProductionOrder> impactedOrder = orderService.impacted(event.equipmentId());
    var planChanges = orderService.plan(event.equipmentId(), event.estimatedRecoveryTime());
    var nodeResults = runWorkflow(dag, actor);
    String analysis = llmService.chat(
        "你是生产运营助手。根据预览数据分别概述受影响的生产订单详情、整体排产和维修建议，提醒用户确认后执行。",
        "用户意图：" + userQuery + "\n 预览数据：" + JsonUtils.toJson(Map.of(
            "event", event, "impactedOrder",impactedOrder," planChanges" , planChanges, "nodeResults", nodeResults, "actions", actions)));

    var pending = new PendingCase(actor, userQuery, dag, event, actions);
    String planId = UUID.randomUUID().toString();
    synchronized (lock) {
      Instant now = Instant.now();
      pendingCases.values().removeIf(plan -> now.isAfter(plan.expiresAt));
      pendingCases.put(planId, pending);
    }

    return Map.of(
        "role", "Orchestrator",
        "planId", planId,
        "intent", pending.intent,
        "dag", pending.dag,
        "expiresAt", pending.expiresAt,
        "status", "待确认",
        "realtimeData", nodeResults,
        "analysis", analysis,
        "confirmation", Map.of(
            "source", "模拟故障事件 / Neo4j 动作",
            "event", definition.event(),
            "actions", actions,
            "planChanges", planChanges,
            "notice", "请核对故障事件、排产变更和维修方案，确认后将执行业务动作。"));
  }

  /** 校验当前 Case 支持的设备和 DAG。 */
  private void validateWorkflow(WorkflowDag dag) {
    dagValidateService.validateDag(dag);
    authorizeService.require(dag.nodes().stream().allMatch(n -> "E018".equals(n.equipmentId())),
        HttpStatus.BAD_REQUEST, "当前确认流程仅支持 E018，请检查计划设备");
  }
  public WorkflowDraftRequest templateDraft(String actor, String planId) {
    synchronized (lock) {
      authorizeService.authorize(actor);
      var pending = pendingCases.get(planId);
      authorizeService.require(pending != null && pending.actor.equals(actor), HttpStatus.NOT_FOUND, "请先运行工作流生成方案");
      authorizeService.require(!Instant.now().isAfter(pending.expiresAt), HttpStatus.CONFLICT, "方案已过期，请重新运行");
      return new WorkflowDraftRequest(pending.intent, pending.dag);
    }
  }

  /** 用户明确确认后，校验并记录模拟事件，然后执行已保存的动作。 */
  public Map<String, Object> confirmWorkflowExecute(String actor, WorkflowExecutionRequest request) {
    synchronized (lock) {
      authorizeService.authorize(actor);
      authorizeService.require(request.confirmed(), HttpStatus.BAD_REQUEST, "请先人工确认故障事件和业务动作");
      var pending = pendingCases.get(request.planId());
      authorizeService.require(pending != null && pending.actor.equals(actor), HttpStatus.NOT_FOUND, "待确认计划不存在，请重新分析");
      authorizeService.require(!Instant.now().isAfter(pending.expiresAt), HttpStatus.CONFLICT, "计划已过期，请重新分析");
      authorizeService.require((request.intent() == null || pending.intent.equals(request.intent()))
          && (request.dag() == null || pending.dag.equals(request.dag())),
          HttpStatus.CONFLICT, "计划内容已变化，请重新分析并确认");
      if (pending.result != null) return pending.result;
      var actionResults = new ArrayList<Object>();
      var realtimeData = writeActions(() -> {
        var currentEvents = data.eventsFor(pending.event.equipmentId());
        authorizeService.require(currentEvents.isEmpty() || currentEvents.equals(List.of(pending.event)), HttpStatus.CONFLICT,
            "故障事件已变化，请重新生成预览");
        var equipment = device(pending.event.equipmentId());
        authorizeService.scope(actor, equipment);
        if (currentEvents.isEmpty()) {
          receiveInTransaction("mes-demo", pending.event);
        } else {
          data.markEquipmentOutage(equipment.equipmentId());
        }
        var result = runWorkflow(pending.dag, actor);
        for (var action : pending.actions) actionResults.add(executeInTransaction(actor, action));
        return result;
      });
      var result = new LinkedHashMap<String, Object>();
      result.put("role", "Orchestrator"); result.put("intent", pending.intent);
      result.put("planId", request.planId()); result.put("dag", pending.dag);
      result.put("event", pending.event); result.put("actionResults", actionResults);
      result.put("realtimeData", realtimeData); result.put("status", "已执行");
      pending.result = result;
      try {
        result.put("analysis", llmService.chat("你是生产运营助手，只依据真实执行回执输出中文方案。",
            "用户意图：" + pending.intent + "\n事件、排产与维修工单执行回执：" + JsonUtils.toJson(result)));
      } catch (RuntimeException e) {
        log.warn("工作流 {} 已提交，但执行说明生成失败", request.planId(), e);
        result.put("analysis", "故障事件、排产调整和维修工单已执行，文字说明生成失败。请查看执行回执。");
      }
      return result;
    }
  }

  /** 数据库回滚时恢复尚未提交的进程内幂等和审计记录。 */
  private <T> T writeActions(Supplier<T> operation) {
    var requestsBefore = new HashMap<>(requests);
    var receiptsBefore = new HashMap<>(receipts);
    int auditSize = audit.size();
    try {
      return data.write(operation);
    } catch (RuntimeException | Error failure) {
      requests.clear();
      requests.putAll(requestsBefore);
      receipts.clear();
      receipts.putAll(receiptsBefore);
      audit.subList(auditSize, audit.size()).clear();
      throw failure;
    }
  }

  /** 取消当前用户的未执行计划。 */
  public Object cancelWorkflowExecute(String actor, String planId) {
    synchronized (lock) {
      authorizeService.authorize(actor);
      var pending = pendingCases.get(planId);
      authorizeService.require(pending != null && pending.actor.equals(actor), HttpStatus.NOT_FOUND, "待确认计划不存在");
      authorizeService.require(pending.result == null, HttpStatus.CONFLICT, "计划已执行，不能取消");
      pendingCases.remove(planId);
      return Map.of("status", "已取消");
    }
  }

  private Map<String, Object> runWorkflow(WorkflowDag dag, String actor) {
    dagValidateService.validateDag(dag);
    FaultEvent  faultEvent =  orderService.getFaultEvent();
    Map<String, Object> data = new LinkedHashMap<>();
    for (WorkflowNode node : dagValidateService.topologicalOrder(dag)) {
      String equipmentId = node.equipmentId();
      switch (node.type()) {
        case "IMPACT_ANALYSIS" -> data.put(node.id(), orderService.impact(actor, equipmentId));
        case "PRODUCTION_PLAN_PREVIEW", "MAINTENANCE_PLAN" -> data.put(node.id(), orderService.preview(actor, faultEvent));
        default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "不支持的工作流节点类型");
      }
    }
    return data;
  }

  /** 返回当前会话中的 Action 执行审计记录。 */
  public Object audits(String actor) {
    synchronized (lock) {
      return List.copyOf(audit);
    }
  }
}
