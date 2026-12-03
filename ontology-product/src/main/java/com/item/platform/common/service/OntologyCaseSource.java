package com.item.platform.common.service;

import com.item.platform.mapper.DatasourceMapper;
import com.item.platform.common.model.models.*;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** 组合演示故障事件与 Neo4j 中的待确认动作。 */
@Service
public class OntologyCaseSource {
  private final DatasourceMapper mapper;

  /** 使用运行时共用的 Neo4j Mapper。 */
  public OntologyCaseSource(DatasourceMapper mapper) {
    this.mapper = mapper;
  }

  /** 使用 E018 最新的故障事件查询对应的排产和维修动作。 */
  @Transactional(readOnly = true)
  public Definition readE018() {
    var events = mapper.selectFaultEvents(null, "E018");
    if (events.isEmpty()) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到 E018 故障事件");
    }
    var event = events.get(0);
    if (event.estimatedRecoveryTime() == null) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "E018 故障事件缺少预计恢复时间");
    }
    var actions = mapper.selectCaseActions(event.eventId(), event.equipmentId(),
        event.estimatedRecoveryTime());
    if (actions.size() != 2 || !"AdjustProductionPlan".equals(actions.get(0).action())
        || !"CreateMaintenanceWorkOrder".equals(actions.get(1).action())
        || actions.stream().anyMatch(action -> isBlank(action.idempotencyKey()))) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "E018 需配置一项排产和一项维修动作，并填写幂等键");
    }
    return new Definition(event, List.copyOf(actions));
  }

  /** 检查数据库文本字段是否已填写。 */
  private static boolean isBlank(String value) {
    return value == null || value.isBlank();
  }

  public record Definition(FaultEvent event, List<ActionRequest> actions) {}
}
