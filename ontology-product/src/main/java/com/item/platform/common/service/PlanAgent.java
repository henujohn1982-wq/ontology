package com.item.platform.common.service;


import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.item.platform.common.model.models.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** Supervisor Agent：负责理解用户意图并生成待确认的工作流计划。 */
@Service
public class PlanAgent {
  private static final Logger log = LoggerFactory.getLogger(PlanAgent.class);
  private final ObjectMapper objectMapper = new ObjectMapper();
  private final LLMService llmService;

  public PlanAgent(LLMService llmService) {
    this.llmService = llmService;
  }

  /** 让 LLM 将自然语言意图转换为严格 JSON 工作流 DAG，不执行任何业务动作。 */
  public WorkflowDag planWorkflow(String userQuery) {
    String systemPrompt = "你是一个企业级 AI Agent 架构中的 Supervisor（全局规划与工作流编排器）。" +
            "你的核心职责是接收用户的复杂业务请求，结合系统预设的 Worker 能力注册表，" +
            "将其拆解为一个结构化的、可执行的 DAG（有向无环图）任务执行计划，" +
//            "你是工作流规划器，" +
            "只能输出一个合法的 JSON 对象。"
            ;
    String prompt = "将用户意图转换为 JSON 工作流 DAG。" +
            "你只能使用以下已注册的 Worker 节点来构建 DAG节点 " +
            "1.IMPACT_ANALYSIS: 分析异常设备的信息，影响的订单和可以维修的工程师 " +
            "2、PRODUCTION_PLAN_PREVIEW：生成排产调整计划 " +
            "3、MAINTENANCE_PLAN：设备维修方案 "
            + "你必须且只能输出一个合法的 JSON 对象，严禁输出任何 Markdown 文本说明、前言或后记。 输出的 JSON 必须严格遵循以下结构: " +
            "{\"nodes\":[{\"id\":\"...\",\"type\":\"...\",\"equipmentId\":\"...\",\"dependsOn\":[\"...\"]}]} 。"
            + "用户意图：" + userQuery;
    try {
      String body = llmService.chat(systemPrompt, prompt);
      log.info("生成工作流计划, body:{}, userQuery:{}", body, userQuery);
      JsonNode node = objectMapper.readTree(body);
      if (node.isTextual()) node = objectMapper.readTree(node.asText());
      return objectMapper.treeToValue(node, WorkflowDag.class);
    } catch (Exception e) {
      log.error("LLM 工作流规划失败, userQuery={}", userQuery, e);
      throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "LLM 工作流规划结果不是合法 DAG JSON", e);
    }
  }

}
