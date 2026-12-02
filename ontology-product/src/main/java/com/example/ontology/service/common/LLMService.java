package com.example.ontology.service.common;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** 统一封装 OpenAI 兼容 LLM 服务的配置、请求和响应处理。 */
@Service
public class LLMService {
  private static final Pattern JSON_CODE_BLOCK =
      Pattern.compile("\\A```(?:json)?[ \\t]*\\R(.*?)\\R```\\z", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

  private final ObjectMapper objectMapper = new ObjectMapper();
  private final HttpClient httpClient = HttpClient.newHttpClient();

  @Value("${llm.api-key:}")
  private String apiKey;

  @Value("${llm.base-url:https://api.openai.com/v1}")
  private String baseUrl;

  @Value("${llm.model:gpt-4o-mini}")
  private String model;

  @Value("${llm.temperature:0.2}")
  private double temperature;

  /** 使用系统提示词和用户提示词调用模型，返回模型生成的文本。 */
  public String chat(String systemPrompt, String userPrompt) {
    String key = apiKey;
    if (key.isBlank()) {
      throw new ResponseStatusException(
          HttpStatus.SERVICE_UNAVAILABLE, "未配置 LLM_API_KEY 或 OPENAI_API_KEY，无法调用 LLM");
    }
    try {
      Map<String, Object> payload =
          Map.of(
              "model", model,
              "temperature", temperature,
              "messages",
                  List.of(
                      Map.of("role", "system", "content", systemPrompt),
                      Map.of("role", "user", "content", userPrompt)));
      HttpRequest request =
          HttpRequest.newBuilder(URI.create(normalizeBaseUrl() + "/chat/completions"))
              .header("Authorization", "Bearer " + key)
              .header("Content-Type", "application/json")
              .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(payload)))
              .build();
      var response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() / 100 != 2) {
        throw new ResponseStatusException(
            HttpStatus.BAD_GATEWAY, "LLM 调用失败：HTTP " + response.statusCode());
      }
      JsonNode root = objectMapper.readTree(response.body());
      String answer = root.path("choices").path(0).path("message").path("content").asText();
      if (answer.isBlank()) {
        throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "LLM 返回内容为空");
      }
      return answer;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "LLM 调用被中断", e);
    } catch (ResponseStatusException e) {
      throw e;
    } catch (Exception e) {
      throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "LLM 调用异常：" + e.getMessage(), e);
    }
  }

  /** 按提示词约定的 JSON 结构调用模型，并将响应反序列化为指定类型。 */
  public <T> T chat(String systemPrompt, String userPrompt, Class<T> responseType) {
    Objects.requireNonNull(responseType, "responseType");
    String answer = chat(systemPrompt + "\n 仅输出符合所要求结构的 JSON。", userPrompt);

    try {
      T result  = objectMapper.readValue(answer, responseType);
      return result;
    } catch (Exception e) {
      throw new IllegalStateException("解析模型输出的逻辑查询 JSON 失败: " + answer, e);
    }

//    try {
//      // 兼容将 JSON 对象或 Markdown 代码块再编码为字符串的响应。
//      if (answer.startsWith("\"")) {
//        answer = objectMapper.readerFor(String.class)
//            .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
//            .<String>readValue(answer).strip();
//      }
//      var codeBlock = JSON_CODE_BLOCK.matcher(answer);
//      String json = codeBlock.matches() ? codeBlock.group(1) : answer;
//      T result =
//          objectMapper
//              .readerFor(responseType)
//              .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
//              .readValue(json);
//      if (result == null) {
//        throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "LLM 返回的 JSON 值为空");
//      }
//      return result;
//    } catch (JsonProcessingException e) {
//      throw new ResponseStatusException(
//          HttpStatus.BAD_GATEWAY, "LLM 返回的 JSON 无法转换为 " + responseType.getSimpleName(), e);
//    }
  }

  private String normalizeBaseUrl() {
    return baseUrl.replaceAll("/+$", "");
  }
}
