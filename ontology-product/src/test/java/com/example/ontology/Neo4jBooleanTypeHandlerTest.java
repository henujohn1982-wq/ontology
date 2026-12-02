package com.example.ontology;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.example.ontology.mapper.type.Neo4jBooleanTypeHandler;
import java.sql.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;

class Neo4jBooleanTypeHandlerTest {
  @ParameterizedTest
  @CsvSource({"true,true", "false,false", "1,true", "0,false", "TRUE,true", "FALSE,false"})
  void readsSupportedValues(String value, boolean expected) throws Exception {
    var result = mock(ResultSet.class);
    when(result.getString("active")).thenReturn(value);
    assertEquals(expected, new Neo4jBooleanTypeHandler().getResult(result, "active"));
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", "unknown", "2"})
  void rejectsInvalidValues(String value) throws Exception {
    var result = mock(ResultSet.class);
    when(result.getString("active")).thenReturn(value);
    assertThrows(SQLException.class,
        () -> new Neo4jBooleanTypeHandler().getNullableResult(result, "active"));
  }
}
