package com.example.ontology.config;

import com.example.ontology.mapper.type.Neo4jBooleanTypeHandler;
import com.example.ontology.mapper.type.Neo4jInstantTypeHandler;
import com.example.ontology.mapper.type.Neo4jStringListTypeHandler;
import org.apache.ibatis.type.TypeHandler;
import org.mybatis.spring.boot.autoconfigure.ConfigurationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 注册 Neo4j 自定义 TypeHandler，避免 XML 解析阶段按类名解析失败。 */
@Configuration
public class MybatisTypeHandlerConfig {
  /** 将自定义 TypeHandler 同时注册到别名和处理器表，兼容 XML 中的显式引用。 */
  @Bean
  public ConfigurationCustomizer neo4jTypeHandlerCustomizer() {
    return configuration -> {
      registerTypeHandler(configuration, Neo4jInstantTypeHandler.class);
      registerTypeHandler(configuration, Neo4jBooleanTypeHandler.class);
      registerTypeHandler(configuration, Neo4jStringListTypeHandler.class);
    };
  }

  /** 兼容全限定类名和简单类名两种写法。 */
  private <T extends TypeHandler<?>> void registerTypeHandler(
      org.apache.ibatis.session.Configuration configuration, Class<T> handlerClass) {
    String canonicalName = handlerClass.getName();
    String simpleName = handlerClass.getSimpleName();
    configuration.getTypeAliasRegistry().registerAlias(canonicalName, handlerClass);
    configuration.getTypeAliasRegistry().registerAlias(simpleName, handlerClass);
    configuration.getTypeHandlerRegistry().register(handlerClass);
  }
}
