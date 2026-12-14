package com.item.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.nio.file.*;
import java.util.UUID;

import static org.mockito.Mockito.*;

import com.item.platform.common.model.models.*;
import com.item.platform.mapper.DatasourceMapper;
import com.item.platform.common.service.PlanAgent;
import com.item.platform.common.service.LLMService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@Import(Neo4jTestConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class RuntimeIntegrationTest {
  private static final Path TEMPLATE_FILE = templateFile();
  private static Path templateFile() {
    try { return Files.createTempDirectory("workflow-api-test-").resolve("templates.json"); }
    catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
  }
  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("ontology.workflow-templates", () -> TEMPLATE_FILE.toString());
  }
  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired DatasourceMapper datasourceMapper;
  @MockitoBean PlanAgent planAgent;
  @MockitoBean LLMService llmService;

  String example(String name) throws Exception {
    return Files.readString(Path.of("examples", name + ".json"));
  }

  void event() throws Exception {
    mvc.perform(
            post("/api/events/mes")
                .header("X-Actor-Id", "mes-demo")
                .contentType("application/json")
                .content(example("event")))
        .andExpect(status().isOk());
  }

  /** 校验接口返回的工单号是合法 UUID，避免测试依赖固定编号。 */
  void assertWorkOrderIdIsUuid(String responseBody) throws Exception {
    JsonNode root = json.readTree(responseBody);
    String workOrderId = root.path("workOrder").path("workOrderId").asText();
    assertFalse(workOrderId.isBlank());
    assertEquals(workOrderId, UUID.fromString(workOrderId).toString());
  }




  /** 两次请求之间的数据库变更无需重启即可读取。 */
  @Test
  void readsCurrentDatabaseStateOnEachRequest() throws Exception {
    mvc.perform(get("/api/objects").header("X-Actor-Id", "leader-l03"))
        .andExpect(jsonPath("$.equipment[0].status").value("正常"))
        .andExpect(jsonPath("$.maintenanceWorkOrders.length()").value(0));
    datasourceMapper.updateEquipmentStatus("E018", "故障停机");
    datasourceMapper.insertWorkOrder(new MaintenanceWorkOrder("MW120", "已创建", "E018",
        "O204", "M007", "故障", "检修", "EV1", java.time.Instant.parse("2026-11-13T14:01:00Z")));
    datasourceMapper.insertWorkOrder(new MaintenanceWorkOrder("MW121", "已创建", "E019",
        "O090", "M009", "故障", "检修", "EV2", java.time.Instant.parse("2026-11-13T14:02:00Z")));
    mvc.perform(get("/api/objects").header("X-Actor-Id", "leader-l03"))
        .andExpect(jsonPath("$.equipment[0].status").value("故障停机"))
        .andExpect(jsonPath("$.maintenanceWorkOrders.length()").value(1))
        .andExpect(jsonPath("$.maintenanceWorkOrders[0].workOrderId").value("MW120"));
  }

  @Test
  void retiredCaseEndpointsAreNotExposed() throws Exception {
    for (String path : List.of("/api/case/understand", "/api/case/plan")) {
      mvc.perform(post(path).header("X-Actor-Id", "leader-l03")
              .contentType("application/json").content("{\"intent\":\"处理 E018 故障\"}"))
          .andExpect(status().isNotFound());
    }
    verifyNoInteractions(planAgent, llmService);
  }

  @Test
  void wholeCaseAndIdempotentReplay() throws Exception {
    event();
    mvc.perform(
            post("/api/query")
                .header("X-Actor-Id", "leader-l03")
                .contentType("application/json")
                .content(example("query")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(2))
        .andExpect(jsonPath("$[0].object.orderId").value("O204"));
    mvc.perform(get("/api/equipment/E018/impact").header("X-Actor-Id", "leader-l03"))
        .andExpect(jsonPath("$.evidence[2].matched").value(false))
        .andExpect(jsonPath("$.recommendedEngineers.length()").value(1));
    for (int i = 0; i < 2; i++)
      assertWorkOrderIdIsUuid(mvc.perform(
              post("/api/actions")
                  .header("X-Actor-Id", "leader-l03")
                  .contentType("application/json")
                  .content(example("resolve")))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.workOrder.workOrderId").isString())
          .andExpect(jsonPath("$.planChanges[0].newStart").value("2026-11-13T14:00:00Z"))
          .andExpect(jsonPath("$.planChanges[1].newStart").value("2026-11-13T16:00:00Z"))
          .andExpect(jsonPath("$.equipmentStatus").value("故障停机"))
          .andReturn().getResponse().getContentAsString());
    mvc.perform(get("/api/audit").header("X-Actor-Id", "leader-l03"))
        .andExpect(jsonPath("$.length()").value(1));
    mvc.perform(get("/api/objects").header("X-Actor-Id", "leader-l03"))
        .andExpect(jsonPath("$.maintenanceWorkOrders.length()").value(1))
        .andExpect(
            jsonPath("$.productionOrders[2].plannedStartTime").value("2026-11-13T08:00:00Z"));
  }

  @Test
  void orderPreviewReadsPersistedFaultState() throws Exception {
    mvc.perform(get("/api/equipment/E018/proposal").header("X-Actor-Id", "leader-l03"))
        .andExpect(status().isConflict());
    mvc.perform(get("/api/equipment/unknown/proposal").header("X-Actor-Id", "leader-l03"))
        .andExpect(status().isNotFound());
    mvc.perform(get("/api/equipment/E019/proposal").header("X-Actor-Id", "leader-l03"))
        .andExpect(status().isForbidden());
    event();
    mvc.perform(get("/api/equipment/E018/impact").header("X-Actor-Id", "leader-l03"))
        .andExpect(jsonPath("$.affectedOrders.length()").value(2))
        .andExpect(jsonPath("$.recommendedEngineers[0].engineerId").value("M007"));
    mvc.perform(get("/api/equipment/E018/proposal").header("X-Actor-Id", "leader-l03"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.planChanges[0].previousStart").value("2026-11-13T10:00:00Z"))
        .andExpect(jsonPath("$.planChanges[1].newStart").value("2026-11-13T16:00:00Z"));
    mvc.perform(post("/api/actions").header("X-Actor-Id", "leader-l03")
            .contentType("application/json").content(example("resolve")))
        .andExpect(status().isOk());
    mvc.perform(get("/api/equipment/E018/proposal").header("X-Actor-Id", "leader-l03"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.planChanges[0].previousStart").value("2026-11-13T14:00:00Z"))
        .andExpect(jsonPath("$.planChanges[1].previousStart").value("2026-11-13T16:00:00Z"));
  }

  @Test
  void rejectsInvalidEngineerWithoutPartialPlanWrite() throws Exception {
    event();
    for (String id : new String[] {"M008", "M009"})
      mvc.perform(
              post("/api/actions")
                  .header("X-Actor-Id", "leader-l03")
                  .contentType("application/json")
                  .content(example("resolve").replace("M007", id)))
          .andExpect(status().isConflict());
    mvc.perform(get("/api/objects").header("X-Actor-Id", "leader-l03"))
        .andExpect(jsonPath("$.productionOrders[0].plannedStartTime").value("2026-11-13T10:00:00Z"))
        .andExpect(jsonPath("$.maintenanceWorkOrders.length()").value(0));
  }

  @Test
  void rejectsNoFaultUnauthorizedAndMalformedDsl() throws Exception {
    mvc.perform(
            post("/api/actions")
                .header("X-Actor-Id", "leader-l03")
                .contentType("application/json")
                .content(example("resolve")))
        .andExpect(status().isConflict());
    mvc.perform(get("/api/objects").header("X-Actor-Id", "outsider"))
        .andExpect(status().isForbidden());
    mvc.perform(get("/api/equipment/E019/impact").header("X-Actor-Id", "leader-l03"))
        .andExpect(status().isForbidden());
    mvc.perform(
            post("/api/query")
                .header("X-Actor-Id", "leader-l03")
                .contentType("application/json")
                .content(example("query").replace("neq", "sql")))
        .andExpect(status().isBadRequest());
  }

  @Test
  void detectsConflictingIdempotencyAndDuplicateBusinessRequest() throws Exception {
    event();
    mvc.perform(
            post("/api/actions")
                .header("X-Actor-Id", "leader-l03")
                .contentType("application/json")
                .content(example("resolve")))
        .andExpect(status().isOk());
    for (String payload :
        new String[] {
          example("resolve").replace("M007", "M009"),
          example("resolve").replace("req-e018-o204-20261113", "different-key")
        })
      mvc.perform(
              post("/api/actions")
                  .header("X-Actor-Id", "leader-l03")
                  .contentType("application/json")
                  .content(payload))
          .andExpect(status().isConflict());
  }

  @Test
  void separateActionsWork() throws Exception {
    event();
    mvc.perform(
            post("/api/actions")
                .header("X-Actor-Id", "leader-l03")
                .contentType("application/json")
                .content(example("AdjustProductionPlan")))
        .andExpect(status().isOk());
    assertWorkOrderIdIsUuid(mvc.perform(
            post("/api/actions")
                .header("X-Actor-Id", "leader-l03")
                .contentType("application/json")
                .content(example("CreateMaintenanceWorkOrder")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.workOrder.workOrderId").isString())
        .andReturn().getResponse().getContentAsString());
  }

  @Test
  void validatesEventAndCompletedOrder() throws Exception {
    mvc.perform(
            post("/api/events/mes")
                .header("X-Actor-Id", "mes-demo")
                .contentType("application/json")
                .content(example("event").replace("14:00:00", "09:00:00")))
        .andExpect(status().isBadRequest());
    event();
    event();
    mvc.perform(
            post("/api/actions")
                .header("X-Actor-Id", "leader-l03")
                .contentType("application/json")
                .content(example("resolve").replace("O204", "O206")))
        .andExpect(status().isConflict());
  }
}
