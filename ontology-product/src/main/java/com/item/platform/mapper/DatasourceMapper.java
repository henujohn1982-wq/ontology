package com.item.platform.mapper;

import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import com.item.platform.common.model.models.*;

/** 查询和更新 Neo4j 业务对象。 */
@Mapper
public interface DatasourceMapper {
  /** 按设备编号查询，编号为空时返回全部设备。 */
  List<Equipment> selectEquipment(@Param("id") String id);

  /** 按订单或设备编号查询生产订单。 */
  List<ProductionOrder> selectProductionOrders(@Param("id") String id,
      @Param("equipmentId") String equipmentId);

  /** 按人员编号查询，编号为空时返回全部维修人员。 */
  List<MaintenanceEngineer> selectMaintenanceEngineers(@Param("id") String id);

  /** 按事件或设备编号查询故障。 */
  List<FaultEvent> selectFaultEvents(@Param("eventId") String eventId,
      @Param("equipmentId") String equipmentId);

  /** 查询指定故障事件的待确认动作，并使用本次事件的恢复时间。 */
  List<ActionRequest> selectCaseActions(@Param("eventId") String eventId,
      @Param("equipmentId") String equipmentId,
      @Param("estimatedRecoveryTime") Instant estimatedRecoveryTime);

  /** 按事件编号查询工单，编号为空时返回全部工单。 */
  List<MaintenanceWorkOrder> selectWorkOrders(@Param("eventId") String eventId);

  /** 获取下一个数字工单编号。 */
  long nextWorkOrderNumber();

  /** 新增故障事件。 */
  void insertFaultEvent(FaultEvent event);

  /** 更新设备状态。 */
  void updateEquipmentStatus(@Param("id") String id, @Param("status") String status);

  /** 更新生产订单的计划起始时间。 */
  void updateOrderStart(@Param("id") String id, @Param("start") Instant start);

  /** 新增维修工单。 */
  void insertWorkOrder(MaintenanceWorkOrder order);
}
