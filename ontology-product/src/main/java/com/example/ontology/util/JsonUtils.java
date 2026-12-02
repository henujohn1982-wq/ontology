package com.example.ontology.util;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Collections;
import java.util.Map;

/** JSON 序列化工具类。 */
@Slf4j
public final class JsonUtils {
  private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper().findAndRegisterModules();

  private JsonUtils() {
    // 工具类不允许实例化。
  }
  private Map<String, Object> parseJsonMap(String json) {
    if (json == null || json.isBlank()) {
      return Collections.emptyMap();
    }
    try {
      return OBJECT_MAPPER.readValue(json, new TypeReference<>() {});
    } catch (Exception e) {
      log.warn("Failed to parse parametersJson from Neo4j: {}", json, e);
      return Collections.emptyMap();
    }
  }
  /** 将对象序列化为 JSON 字符串。 */
  public static String toJson(Object value) {
    try {
      return OBJECT_MAPPER.writeValueAsString(value);
    } catch (Exception e) {
      throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "业务数据序列化失败", e);
    }
  }
}
