package com.item.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.item.platform.config.MybatisTypeHandlerConfig;
import com.item.platform.mapper.type.Neo4jBooleanTypeHandler;
import com.item.platform.mapper.type.Neo4jInstantTypeHandler;
import com.item.platform.mapper.type.Neo4jStringListTypeHandler;
import java.time.Instant;
import java.util.List;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

class MybatisTypeHandlerConfigTest {
  @Test
  void registersNeo4jTypeHandlersForAliasAndJavaTypeLookup() {
    var configuration = new Configuration();
    new MybatisTypeHandlerConfig().neo4jTypeHandlerCustomizer().customize(configuration);

    assertEquals(
        Neo4jInstantTypeHandler.class,
        configuration.getTypeAliasRegistry().resolveAlias(Neo4jInstantTypeHandler.class.getName()));
    assertEquals(
        Neo4jInstantTypeHandler.class,
        configuration.getTypeAliasRegistry().resolveAlias(Neo4jInstantTypeHandler.class.getSimpleName()));
    assertNotNull(configuration.getTypeHandlerRegistry().getTypeHandler(Instant.class));
    assertNotNull(configuration.getTypeHandlerRegistry().getTypeHandler(Boolean.class));
    assertNotNull(configuration.getTypeHandlerRegistry().getTypeHandler(List.class));
    assertEquals(
        Neo4jBooleanTypeHandler.class,
        configuration.getTypeHandlerRegistry().getTypeHandler(Boolean.class).getClass());
    assertEquals(
        Neo4jStringListTypeHandler.class,
        configuration.getTypeHandlerRegistry().getTypeHandler(List.class).getClass());
  }
}
