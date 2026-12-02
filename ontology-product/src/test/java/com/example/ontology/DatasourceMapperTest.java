package com.example.ontology;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.example.ontology.mapper.DatasourceMapper;
import java.io.InputStream;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.*;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;

/** Exercises real MyBatis XML/constructor/type-handler mapping against JDBC result sets. */
class DatasourceMapperTest {
  @Test
  void mapsAllDomainTypesThroughMyBatis() throws Exception {
    var source = mock(DataSource.class);
    var connection = mock(Connection.class);
    var faultStatement = new AtomicReference<PreparedStatement>();
    var actionStatement = new AtomicReference<PreparedStatement>();
    when(source.getConnection()).thenReturn(connection);
    when(connection.getAutoCommit()).thenReturn(true);
    when(connection.prepareStatement(anyString())).thenAnswer(call -> {
      String query = call.getArgument(0);
      Map<String, Object> row = new LinkedHashMap<>();
      if (query.contains("MATCH (n:Equipment)")) {
        row.putAll(Map.of("equipmentId", "E018", "name", "设备", "status", "故障停机", "location", "L03", "productionLineId", "L03"));
      } else if (query.contains("MATCH (n:ProductionOrder)")) {
        row.putAll(Map.of("orderId", "O204", "productId", "P1", "plannedStartTime", "2026-11-13T18:00:00+08:00[Asia/Shanghai]", "status", "生产中", "equipmentId", "E018", "durationMinutes", 120));
      } else if (query.contains("MATCH (n:MaintenanceEngineer)")) {
        var array = mock(java.sql.Array.class);
        when(array.getArray()).thenReturn(new String[]{"E018", "CNC"});
        row.putAll(Map.of("engineerId", "M007", "name", "张工", "active", "true", "certifications", array));
      } else if (query.contains("MATCH (a:ActionExecution")) {
        assertTrue(query.contains("MATCH (a:ActionExecution {eventId: ?, equipmentId: ?})"));
        assertTrue(query.contains("? AS estimatedRecoveryTime"));
        row.putAll(Map.of("action", "CreateMaintenanceWorkOrder", "equipmentId", "E018",
            "productionOrderId", "O204", "assigneeId", "M007", "reason", "设备故障",
            "repairPlan", "检修", "estimatedRecoveryTime", "2026-11-13T14:00:00Z",
            "eventId", "EV1", "idempotencyKey", "test-repair"));
      } else if (query.contains("MATCH (e:EquipmentFailureEvent|FaultEvent)")) {
        assertTrue(query.contains("? AS requestedEventId"));
        assertTrue(query.contains("? AS requestedEquipmentId"));
        row.putAll(Map.of("eventId", "EV1", "eventType", "EquipmentFailure", "equipmentId", "E018",
            "occurredAt", "2026-11-13T10:30:00Z", "estimatedRecoveryTime", "2026-11-13T14:00:00Z",
            "source", "MES", "description", "主轴报警"));
      } else if (query.contains("MATCH (n:MaintenanceWorkOrder)")) {
        row.putAll(Map.of("workOrderId", "MW105", "status", "已创建", "equipmentId", "E018",
            "productionOrderId", "O204", "assigneeId", "M007", "reason", "设备故障",
            "repairPlan", "检修", "eventId", "EV1", "createdAt", "2026-11-13T14:01:00Z"));
      } else fail("Unexpected Cypher: " + query);
      var prepared = statement(connection, row);
      if (query.contains("AS requestedEventId")) {
        faultStatement.set(prepared);
      }
      if (query.contains("MATCH (a:ActionExecution")) {
        actionStatement.set(prepared);
      }
      return prepared;
    });
    var config = new Configuration(new Environment("test", new JdbcTransactionFactory(), source));
    try (InputStream xml = getClass().getResourceAsStream("/mapper/DatasourceMapper.xml")) {
      new XMLMapperBuilder(xml, config, "mapper/DatasourceMapper.xml", config.getSqlFragments()).parse();
    }
    try (var session = new SqlSessionFactoryBuilder().build(config).openSession()) {
      var mapper = session.getMapper(DatasourceMapper.class);
      assertEquals("L03", mapper.selectEquipment(null).get(0).productionLineId());
      var order = mapper.selectProductionOrders(null, null).get(0);
      assertEquals(Instant.parse("2026-11-13T10:00:00Z"), order.plannedStartTime());
      assertEquals(120, order.durationMinutes());
      var engineer = mapper.selectMaintenanceEngineers(null).get(0);
      assertTrue(engineer.active());
      assertEquals(List.of("E018", "CNC"), engineer.certifications());
      var fault = mapper.selectFaultEvents(null, "E018").get(0);
      assertEquals("E018", fault.equipmentId());
      assertEquals(Instant.parse("2026-11-13T14:00:00Z"), fault.estimatedRecoveryTime());
      verify(faultStatement.get()).setNull(1, Types.VARCHAR);
      verify(faultStatement.get()).setString(2, "E018");
      var action = mapper.selectCaseActions(fault.eventId(), fault.equipmentId(), fault.estimatedRecoveryTime()).get(0);
      verify(actionStatement.get()).setString(1, "EV1");
      verify(actionStatement.get()).setString(2, "E018");
      verify(actionStatement.get()).setString(3, "2026-11-13T14:00:00Z");
      assertEquals("test-repair", action.idempotencyKey());
      assertEquals(Instant.parse("2026-11-13T14:00:00Z"), action.estimatedRecoveryTime());
      var workOrder = mapper.selectWorkOrders("EV1").get(0);
      assertEquals("MW105", workOrder.workOrderId());
      assertEquals(Instant.parse("2026-11-13T14:01:00Z"), workOrder.createdAt());
    }
  }

  private PreparedStatement statement(Connection connection, Map<String, Object> row) throws Exception {
    var statement = mock(PreparedStatement.class);
    var result = mock(ResultSet.class);
    var metadata = mock(ResultSetMetaData.class);
    var columns = new ArrayList<>(row.keySet());
    when(metadata.getColumnCount()).thenReturn(columns.size());
    for (int i = 0; i < columns.size(); i++) {
      String column = columns.get(i);
      when(metadata.getColumnLabel(i + 1)).thenReturn(column);
      when(metadata.getColumnName(i + 1)).thenReturn(column);
      when(metadata.getColumnType(i + 1)).thenReturn(Types.VARCHAR);
      when(metadata.getColumnClassName(i + 1)).thenReturn(String.class.getName());
      if (row.get(column) instanceof String value) when(result.getString(column)).thenReturn(value);
      if (row.get(column) instanceof Integer value) when(result.getInt(column)).thenReturn(value);
      if (row.get(column) instanceof Boolean value) when(result.getBoolean(column)).thenReturn(value);
      if (row.get(column) instanceof java.sql.Array value) when(result.getArray(column)).thenReturn(value);
    }
    var index = new AtomicInteger();
    when(result.next()).thenAnswer(call -> index.getAndIncrement() == 0);
    when(result.getMetaData()).thenReturn(metadata);
    when(statement.execute()).thenReturn(true);
    when(statement.getResultSet()).thenReturn(result);
    when(statement.getUpdateCount()).thenReturn(-1);
    when(statement.getConnection()).thenReturn(connection);
    return statement;
  }
}
