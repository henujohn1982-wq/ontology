package com.item.platform.common.llm;

import jakarta.validation.constraints.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import java.net.URI;

/**
 * OpenAI 兼容模型服务配置。
 */
@Getter
@Setter
@Validated
@NoArgsConstructor
@Component
@ConfigurationProperties(prefix = "llm")
public class LlmProperties {

    private String apiKey = "";

    @NotNull
    private URI baseUrl = URI.create("https://api.openai.com/v1");

    @NotBlank
    private String model = "gpt-4o-mini";

    @DecimalMin("0.0")
    @DecimalMax("2.0")
    private double temperature = 0.3;

    private String systemPrompt = "";

    @Min(1)
    /** Maximum completion tokens accepted by the upstream model. */
    @Max(131072)
    private int maxTokens = 32768;

    /**
     * 仅允许部署配置固定的 HTTP(S) 模型地址，拒绝相对 URI 和其他协议。
     *
     * @return 基础地址是否有效
     */
    @AssertTrue(message = "llm.base-url 必须是绝对 HTTP(S) 地址")
    public boolean isBaseUrlValid() {
        if (baseUrl == null || !baseUrl.isAbsolute()) {
            return false;
        }
        return "http".equalsIgnoreCase(baseUrl.getScheme()) || "https".equalsIgnoreCase(baseUrl.getScheme());
    }
}
