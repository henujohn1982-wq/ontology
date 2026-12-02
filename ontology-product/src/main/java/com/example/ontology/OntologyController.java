package com.example.ontology;

import static com.example.ontology.Model.*;

import com.example.ontology.service.common.AuthorizeService;
import com.example.ontology.service.common.RuntimeService;
import com.example.ontology.service.common.OrderService;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.io.IOException;

import org.springframework.core.io.ClassPathResource;
import org.springframework.web.bind.annotation.*;

/** 本体元数据、实例数据和运行时 Action 的 REST 接口。 */
@Tag(name = "本体")
@RestController
@RequestMapping("/api")
public class OntologyController {
  private final RuntimeService runtime;
  private final OrderService orderService;
  private final AuthorizeService authorizeService;
  private final ObjectMapper mapper;

  /** 注入本体运行时、授权和订单服务以及 JSON 解析器。 */
  public OntologyController(
      RuntimeService runtime, ObjectMapper mapper, AuthorizeService authorizeService,
      OrderService orderService) {
    this.runtime = runtime;
    this.orderService = orderService;
    this.mapper = mapper;
    this.authorizeService = authorizeService;
  }

  @Operation(summary = "返回本体对象、关系、规则和 Action 定义")
  @GetMapping("/ontology")
  public Object definition(@RequestHeader("X-Actor-Id") String actor) throws IOException {
    authorizeService.authorize(actor);
    try (var in = new ClassPathResource("ontology.json").getInputStream()) {
      return mapper.readTree(in);
    }
  }

  @Operation(summary = "返回静态本体实例数据")
  @GetMapping("/instances")
  public Object instances(@RequestHeader("X-Actor-Id") String actor) throws IOException {
    authorizeService.authorize(actor);
    try (var input = new ClassPathResource("ontology-instances.json").getInputStream()) {
      return mapper.readTree(input);
    }
  }

  @Operation(summary = "返回 Neo4j 中当前的业务对象")
  @GetMapping("/objects")
  public Object objects(@RequestHeader("X-Actor-Id") String actor) {
    authorizeService.authorize(actor);
    return runtime.snapshot(actor);
  }

  @Operation(summary = "接收 MES 上报的设备故障事件")
  @PostMapping("/events/mes")
  public Object event(
      @RequestHeader("X-Actor-Id") String actor, @Valid @RequestBody FaultEvent event) {
    return runtime.receive(actor, event);
  }

  @Operation(summary = "执行经过白名单校验的本体逻辑查询")
  @PostMapping("/query")
  public Object query(@RequestHeader("X-Actor-Id") String actor, @RequestBody Query query) {
    authorizeService.authorize(actor);
    return runtime.query(actor, query);
  }

  @Operation(summary = "返回故障影响订单、规则证据和维修人员建议")
  @GetMapping("/equipment/{id}/impact")
  public Object impact(@RequestHeader("X-Actor-Id") String actor, @PathVariable String id) {
    authorizeService.authorize(actor);
    return orderService.impact(actor, id);
  }

  @Operation(summary = "预览排产调整和维修方案")
  @GetMapping("/equipment/{id}/proposal")
  public Object preview(@RequestHeader("X-Actor-Id") String actor, @PathVariable String id) {
    authorizeService.authorize(actor);
    return orderService.preview(actor, id);
  }

  @Operation(summary = "执行排产调整或维修工单 Action")
  @PostMapping("/actions")
  public Object execute(
      @RequestHeader("X-Actor-Id") String actor, @Valid @RequestBody ActionRequest request) {
    authorizeService.authorize(actor);
    return runtime.execute(actor, request);
  }

  @Operation(summary = "返回 Action 审计记录")
  @GetMapping("/audit")
  public Object audit(@RequestHeader("X-Actor-Id") String actor) {
    authorizeService.authorize(actor);
    return runtime.audits(actor);
  }
}
