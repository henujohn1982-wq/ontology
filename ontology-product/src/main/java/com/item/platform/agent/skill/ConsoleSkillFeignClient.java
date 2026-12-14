package com.item.platform.agent.skill;

import com.item.platform.agent.RuntimeAgent;
import com.item.platform.agent.model.AgentDefinition.RuntimeSkill;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;
import java.util.Map;

/** 通过 Nacos 服务发现调用 Console Skill 运行时接口。 */
@FeignClient(name = "aisgm-console", contextId = "consoleSkillRuntime")
public interface ConsoleSkillFeignClient {

    @GetMapping(value = "/internal/v1/runtime/skills", produces = MediaType.APPLICATION_JSON_VALUE)
    List<RuntimeSkill> listPublished(@RequestParam("agentCode") String agentCode);

    @GetMapping(value = "/internal/v1/runtime/agents", produces = MediaType.APPLICATION_JSON_VALUE)
    List<RuntimeAgent> listAgents();

    @GetMapping(value = "/internal/v1/runtime/agents/welcome", produces = MediaType.APPLICATION_JSON_VALUE)
    Map<String, Object> welcome();
}