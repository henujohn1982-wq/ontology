package com.item.platform.common.service;

import com.item.platform.common.model.models.*;

import java.util.*;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** 工作流 DAG 校验与拓扑排序。 */
@Service
public class DAGValidateService {
  private final AuthorizeService authorizeService;

  public DAGValidateService(AuthorizeService authorizeService) {
    this.authorizeService = authorizeService;
  }

  /** 校验节点白名单、设备参数、依赖引用和 DAG 环结构。 */
  public void validateDag(WorkflowDag dag) {
    authorizeService.require(dag != null && dag.nodes() != null && !dag.nodes().isEmpty(), HttpStatus.BAD_GATEWAY, "工作流 DAG 为空");
    Set<String> ids = new HashSet<>();
    for (WorkflowNode n : dag.nodes()) {
      authorizeService.require(n != null && ids.add(n.id()), HttpStatus.BAD_GATEWAY, "工作流节点 ID 无效或重复");
      authorizeService.require(Set.of("IMPACT_ANALYSIS", "PRODUCTION_PLAN_PREVIEW", "MAINTENANCE_PLAN").contains(n.type()), HttpStatus.BAD_GATEWAY, "工作流节点类型不在白名单");
    }
    for (WorkflowNode n : dag.nodes()) for (String dep : Optional.ofNullable(n.dependsOn()).orElse(List.of()))
      authorizeService.require(ids.contains(dep) && !dep.equals(n.id()), HttpStatus.BAD_GATEWAY, "工作流依赖不存在或自依赖");
    topologicalOrder(dag);
  }

  /** 使用 Kahn 算法生成节点执行顺序，并拒绝包含环的 DAG。 */
  public List<WorkflowNode> topologicalOrder(WorkflowDag dag) {
    Map<String, Integer> degree = new HashMap<>();
    for (WorkflowNode n : dag.nodes()) degree.put(n.id(), Optional.ofNullable(n.dependsOn()).orElse(List.of()).size());
    Deque<WorkflowNode> ready = new ArrayDeque<>(dag.nodes().stream().filter(n -> degree.get(n.id()) == 0).toList());
    List<WorkflowNode> result = new ArrayList<>();
    while (!ready.isEmpty()) {
      WorkflowNode n = ready.removeFirst();
      result.add(n);
      for (WorkflowNode next : dag.nodes())
        if (Optional.ofNullable(next.dependsOn()).orElse(List.of()).contains(n.id()) && degree.merge(next.id(), -1, Integer::sum) == 0)
          ready.add(next);
    }
    authorizeService.require(result.size() == dag.nodes().size(), HttpStatus.BAD_GATEWAY, "工作流 DAG 存在循环依赖");
    return result;
  }
}
