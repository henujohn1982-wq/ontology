package com.item.platform.common.llm;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;


/** 注册 Skill 对话使用的 OpenAI 兼容客户端。 */
@Configuration(proxyBeanMethods = false)
public class LlmConfiguration {

    @Bean
    OpenAiCompatibleLlmClient llmClient(LlmProperties properties) {
        return new OpenAiCompatibleLlmClient(properties);
    }
}
