package com.item.platform.common.service;

import com.item.platform.mapper.DatasourceMapper;
import com.item.platform.common.model.models.*;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 按业务请求访问 Neo4j，并管理写操作的事务。 */
@Service
public class DataSourceService {
  private final DatasourceMapper mapper;
  private final TransactionTemplate transaction;

  /** 使用 Spring 管理的 JDBC 事务和 MyBatis Mapper。 */
  public DataSourceService(DatasourceMapper mapper, PlatformTransactionManager manager) {
    this.mapper = mapper;
    this.transaction = new TransactionTemplate(manager);
  }

  /** 在一个事务中执行整组数据库操作。 */
  <T> T write(Supplier<T> operation) {
    return transaction.execute(status -> operation.get());
  }

  /** 查询设备。 */
  List<Equipment> equipment() {
    return mapper.selectEquipment(null);
  }

  /** 按编号查询设备。 */
  Equipment equipment(String id) {
    return first(mapper.selectEquipment(id));
  }

  /** 查询全部订单。 */
  List<ProductionOrder> orders() {
    return mapper.selectProductionOrders(null, null);
  }

  /** 查询指定设备上的订单。 */
  List<ProductionOrder> ordersFor(String equipmentId) {
    return mapper.selectProductionOrders(null, equipmentId);
  }

  /** 按编号查询订单。 */
  ProductionOrder order(String id) {
    return id == null ? null : first(mapper.selectProductionOrders(id, null));
  }

  /** 查询维修人员。 */
  List<MaintenanceEngineer> engineers() {
    return mapper.selectMaintenanceEngineers(null);
  }

  /** 按编号查询维修人员。 */
  MaintenanceEngineer engineer(String id) {
    return id == null ? null : first(mapper.selectMaintenanceEngineers(id));
  }

  /** 查询全部故障事件。 */
  List<FaultEvent> events() {
    return mapper.selectFaultEvents(null, null);
  }

  /** 查询设备对应的故障事件。 */
  List<FaultEvent> eventsFor(String equipmentId) {
    return mapper.selectFaultEvents(null, equipmentId);
  }

  /** 按编号查询故障事件。 */
  FaultEvent event(String id) {
    return id == null ? null : first(mapper.selectFaultEvents(id, null));
  }

  /** 查询维修工单，可按事件过滤。 */
  List<MaintenanceWorkOrder> workOrders(String eventId) {
    return mapper.selectWorkOrders(eventId);
  }

  /** 使用 UUID 生成维修工单编号，避免顺序号冲突。 */
  String nextWorkOrderId() {
    return UUID.randomUUID().toString();
  }

  /** 保存故障事件并更新设备状态。 */
  void recordFault(FaultEvent event) {
    mapper.insertFaultEvent(event);
    markEquipmentOutage(event.equipmentId());
  }

  /** 将已确认的故障设备更新为停机状态。 */
  void markEquipmentOutage(String equipmentId) {
    mapper.updateEquipmentStatus(equipmentId, "故障停机");
  }

  /** 保存订单排产时间。 */
  void reschedule(Change change) {
    mapper.updateOrderStart(change.orderId(), change.newStart());
  }

  /** 保存维修工单。 */
  void createWorkOrder(MaintenanceWorkOrder order) {
    mapper.insertWorkOrder(order);
  }

  /** 读取单条查询结果。 */
  private static <T> T first(List<T> rows) {
    return rows.isEmpty() ? null : rows.get(0);
  }
}
