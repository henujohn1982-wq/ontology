package com.item.platform.common.service;

import com.item.platform.common.model.models.*;

import java.time.Instant;
import java.util.*;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** 订单故障影响分析及排产、维修方案预览。 */
@Service
public class OrderService {
  @Autowired
  private  DataSourceService dataSourceService;
  @Autowired
  private AuthorizeService authorizeService;

  /** 按编号获取设备，预览时模拟故障停机。 */
  private Equipment device(String id) {
    Equipment e = dataSourceService.equipment(id);
    authorizeService.require(e != null, HttpStatus.NOT_FOUND, "设备不存在");
    return e;
  }

  /** 根据设备故障状态筛选未完成订单，并按计划开始时间排序。 */
  List<ProductionOrder> impacted(String deviceId) {
    Equipment equipment = device(deviceId);
    List<ProductionOrder>  productionOrders = dataSourceService.ordersFor(deviceId);
    return impacted(equipment, productionOrders);
  }

  /** 按故障状态和订单状态筛选受影响的订单。 */
  private List<ProductionOrder> impacted(Equipment equipment, List<ProductionOrder> orders) {
    return orders.stream()
        .filter(o -> "故障停机".equals(equipment.status()) && !"已完成".equals(o.status()))
        .sorted(
            Comparator.comparing(ProductionOrder::plannedStartTime)
                .thenComparing(ProductionOrder::orderId))
        .toList();
  }

  /** 应用 EquipmentOutageImpact 规则识别受影响订单。 */
  public Object impact(String actor, String id) {
    var equipment = device(id);
    authorizeService.scope(actor, equipment);
    var orders = dataSourceService.ordersFor(id).stream()
        .sorted(Comparator.comparing(ProductionOrder::orderId))
        .toList();
    var evidence =
        orders.stream()
            .map(
                o ->
                    new Evidence(
                        "EquipmentOutageImpact",
                        o.orderId(),
                        equipment.status().equals("故障停机") && !o.status().equals("已完成"),
                        Map.of(
                            "equipmentId",
                            id,
                            "equipmentStatus",
                            equipment.status(),
                            "orderStatus",
                            o.status())))
            .toList();
    var engineerList = dataSourceService.engineers().stream()
            .filter(e -> e.active() && e.certifications().contains(id))
            .toList();
    return Map.of(
        "affectedOrders", impacted(equipment, orders).stream()
            .sorted(Comparator.comparing(ProductionOrder::orderId))
            .toList(),
        "evidence", evidence,
        "recommendedEngineers", engineerList);
  }
  /** 获取 E018 工作流使用的最新故障事件。 */
  public FaultEvent getFaultEvent() {
    return latestFaultEvent("E018");
  }

  /** 查询设备最新故障，缺少故障时返回业务冲突。 */
  private FaultEvent latestFaultEvent(String id) {
    List<FaultEvent> events = dataSourceService.eventsFor(id);
    authorizeService.require(!events.isEmpty(), HttpStatus.CONFLICT, "设备没有故障事件");
    return events.getFirst();
  }

  /** 从预计恢复时间开始，为受影响订单计算连续排产调整方案。 */
  List<Change> plan(String deviceId, Instant recovery) {
    return plan(impacted(deviceId), recovery);
  }

  /**
   * 根据已经筛选的订单生成排产变更。
   * @param orders 受影响的订单
   * @param recovery 设备恢复时间
   * @return
   */
  private List<Change> plan(List<ProductionOrder> orders, Instant recovery) {
    var changes = new ArrayList<Change>();
    Instant cursor = recovery;
    for (var o : orders) {
      Instant start = o.plannedStartTime().isAfter(cursor) ? o.plannedStartTime() : cursor;
      changes.add(new Change(o.orderId(), o.plannedStartTime(), start, o.durationMinutes()));
      cursor = start.plusSeconds(o.durationMinutes() * 60L);
    }
    // 按原计划时间计算新开工时间后，再按订单编号输出变更。
    return changes.stream().sorted(Comparator.comparing(Change::orderId)).toList();
  }
  /** 生成排产调整和维修方案预览。 */
  public Object preview(String actor, String id) {
    authorizeService.scope(actor, device(id));
    return preview(actor, latestFaultEvent(id));
  }
  /** 生成排产调整和维修方案预览。 */
  public Object preview(String actor, FaultEvent event) {
    return Map.of(
        "event",
        event,
        "planChanges",
        plan(event.equipmentId(), event.estimatedRecoveryTime()),
        "repairPlan",
        "停机隔离与挂牌；检查主轴及报警日志；更换故障部件；试运行并经生产负责人验收。维修完成前禁止恢复生产。");
  }
}
