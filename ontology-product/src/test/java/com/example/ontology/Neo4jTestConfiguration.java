package com.example.ontology;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static com.example.ontology.Model.*;

import com.example.ontology.mapper.DatasourceMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import org.springframework.core.io.ClassPathResource;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.*;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

/** 使用可回滚的 Mapper 测试数据替代外部 Neo4j。 */
@TestConfiguration(proxyBeanMethods = false)
class Neo4jTestConfiguration {
  record Fixture(DatasourceMapper mapper, PlatformTransactionManager manager) {}

  private record Rows(List<Equipment> equipment, List<ProductionOrder> orders,
      List<FaultEvent> events, List<MaintenanceWorkOrder> workOrders) {
    Rows copy() {
      return new Rows(new ArrayList<>(equipment), new ArrayList<>(orders),
          new ArrayList<>(events), new ArrayList<>(workOrders));
    }
  }

  /** 从示例数据恢复故障发生前的状态，为每个测试上下文提供独立的存储。 */
  @Bean
  Fixture fixture() throws IOException {
    var json = new ObjectMapper().registerModule(new JavaTimeModule());
    JsonNode objects;
    try (var input = new ClassPathResource("ontology-instances.json").getInputStream()) {
      objects = json.readTree(input).required("objects");
    }

    var equipment = new ArrayList<>(readRows(json, objects, "Equipment", Equipment.class));
    equipment.replaceAll(row -> new Equipment(row.equipmentId(), row.name(), "正常",
        row.location(), row.productionLineId()));
    var orders = new ArrayList<>(readRows(json, objects, "ProductionOrder", ProductionOrder.class));
    var engineers = readRows(json, objects, "MaintenanceEngineer", MaintenanceEngineer.class);
    var rows = new AtomicReference<>(new Rows(equipment, orders, new ArrayList<>(), new ArrayList<>()));

    return new Fixture(createMapper(rows, engineers), createTransactionManager(rows));
  }

  /** 按现有实例文件的对象类型读取测试数据。 */
  private static <T> List<T> readRows(ObjectMapper json, JsonNode objects, String name, Class<T> type)
      throws IOException {
    return json.readerForListOf(type).readValue(objects.required(name));
  }

  /** 模拟查询过滤和持久化写入，供真实 API 请求复用。 */
  private static DatasourceMapper createMapper(AtomicReference<Rows> rows,
      List<MaintenanceEngineer> engineers) {
    var mapper = mock(DatasourceMapper.class);
    when(mapper.selectEquipment(nullable(String.class))).thenAnswer(call ->
        filtered(rows.get().equipment(), row -> matches(call.getArgument(0), row.equipmentId())));
    when(mapper.selectProductionOrders(nullable(String.class), nullable(String.class))).thenAnswer(call ->
        filtered(rows.get().orders(), row -> matches(call.getArgument(0), row.orderId())
            && matches(call.getArgument(1), row.equipmentId())));
    when(mapper.selectMaintenanceEngineers(nullable(String.class))).thenAnswer(call ->
        filtered(engineers, row -> matches(call.getArgument(0), row.engineerId())));
    when(mapper.selectFaultEvents(nullable(String.class), nullable(String.class))).thenAnswer(call ->
        filtered(rows.get().events(), row -> matches(call.getArgument(0), row.eventId())
            && matches(call.getArgument(1), row.equipmentId())));
    when(mapper.selectWorkOrders(nullable(String.class))).thenAnswer(call ->
        filtered(rows.get().workOrders(), row -> matches(call.getArgument(0), row.eventId())));
    when(mapper.nextWorkOrderNumber()).thenAnswer(call -> rows.get().workOrders().stream()
        .map(MaintenanceWorkOrder::workOrderId).filter(id -> id.matches("MW[0-9]+"))
        .mapToLong(id -> Long.parseLong(id.substring(2))).max().orElse(104) + 1);
    doAnswer(call -> {
      rows.get().events().add(call.getArgument(0));
      return null;
    }).when(mapper).insertFaultEvent(any(FaultEvent.class));
    doAnswer(call -> {
      rows.get().workOrders().add(call.getArgument(0));
      return null;
    }).when(mapper).insertWorkOrder(any(MaintenanceWorkOrder.class));
    doAnswer(call -> {
      rows.get().equipment().replaceAll(row -> row.equipmentId().equals(call.getArgument(0))
          ? new Equipment(row.equipmentId(), row.name(), call.getArgument(1), row.location(),
              row.productionLineId())
          : row);
      return null;
    }).when(mapper).updateEquipmentStatus(anyString(), anyString());
    doAnswer(call -> {
      rows.get().orders().replaceAll(row -> row.orderId().equals(call.getArgument(0))
          ? new ProductionOrder(row.orderId(), row.productId(), call.getArgument(1), row.status(),
              row.equipmentId(), row.durationMinutes())
          : row);
      return null;
    }).when(mapper).updateOrderStart(anyString(), any(Instant.class));
    return mapper;
  }

  /** 在事务开始时保存快照，回滚时恢复所有表。 */
  private static PlatformTransactionManager createTransactionManager(AtomicReference<Rows> rows) {
    class SnapshotStatus extends SimpleTransactionStatus {
      private final Rows snapshot = rows.get().copy();
    }
    return new PlatformTransactionManager() {
      @Override
      public TransactionStatus getTransaction(TransactionDefinition definition) {
        return new SnapshotStatus();
      }

      @Override
      public void commit(TransactionStatus status) {
        if (status.isRollbackOnly()) {
          rollback(status);
        }
      }

      @Override
      public void rollback(TransactionStatus status) {
        rows.set(((SnapshotStatus) status).snapshot);
      }
    };
  }

  @Bean
  @Primary
  DatasourceMapper fixtureMapper(Fixture fixture) {
    return fixture.mapper();
  }

  @Bean
  @Primary
  PlatformTransactionManager fixtureTransactionManager(Fixture fixture) {
    return fixture.manager();
  }

  private static boolean matches(String expected, String actual) {
    return expected == null || expected.equals(actual);
  }

  private static <T> List<T> filtered(List<T> rows, Predicate<T> filter) {
    return rows.stream().filter(filter).toList();
  }
}
