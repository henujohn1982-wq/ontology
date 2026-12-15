package com.item.platform.knowledge;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.net.URI;

/**
 * LightRAG 知识库查询配置。
 */
@Getter
@Setter
@Validated
@ConfigurationProperties(prefix = "nlp.lightrag")
public class LightRagProperties {

    @NotNull
    private URI baseUrl;

    private String apiToken = "";

    @NotBlank
    @Pattern(regexp = "local|global|hybrid|naive|mix",
            message = "nlp.lightrag.mode 仅支持 local/global/hybrid/naive/mix")
    private String mode = "mix";

    @NotBlank
    private String responseType = "Multiple Paragraphs";

    private boolean includeReferences = true;

    private boolean includeChunkContent;

    /** 限制图谱实体/关系候选数量，避免 mix 模式引入过多无关上下文。 */
    private int topK = 10;

    /** 向量召回并重排后保留的文本块数量。 */
    private int chunkTopK = 8;

    /** 实体上下文的 token 预算。 */
    private int maxEntityTokens = 3000;

    /** 关系上下文的 token 预算。 */
    private int maxRelationTokens = 3000;

    /** 单次查询的总上下文 token 上限。 */
    private int maxTotalTokens = 12000;

    /** 有可用重排模型时启用重排，优先保留与问题最相关的文本块。 */
    private boolean enableRerank = true;

    /** 传给 LightRAG 的最近完整对话轮数，避免旧主题影响当前回答。 */
    private int historyTurns = 2;

    /** 限制答案只能依据召回知识，避免模型补充未证实事实。 */
    private String userPrompt = "只依据检索到的知识回答问题；如果知识不足或问题与知识无关，只回答‘知识库中没有足够信息’，禁止猜测、补充未被知识支持的事实。回答聚焦当前问题，不扩展到其他错误码、厂商或场景。";

    /**
     * 仅允许部署配置固定的 HTTP(S) 服务地址。
     *
     * @return 基础地址是否合法
     */
    @AssertTrue(message = "nlp.lightrag.base-url 必须是绝对 HTTP(S) 地址")
    public boolean isBaseUrlValid() {
        if (baseUrl == null || !baseUrl.isAbsolute()) {
            return false;
        }
        return "http".equalsIgnoreCase(baseUrl.getScheme()) || "https".equalsIgnoreCase(baseUrl.getScheme());
    }
}
