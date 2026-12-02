package com.example.ontology.mapper.type;

import java.sql.*;
import java.util.*;
import org.apache.ibatis.type.*;

/** 将 Neo4j 字符串数组映射为维修资质列表。 */
@MappedTypes(List.class)
@MappedJdbcTypes(value = JdbcType.ARRAY, includeNullJdbcType = true)
public class Neo4jStringListTypeHandler extends BaseTypeHandler<List<String>> {
  @Override public void setNonNullParameter(PreparedStatement ps, int i, List<String> values, JdbcType type)
      throws SQLException {
    ps.setArray(i, ps.getConnection().createArrayOf("STRING", values.toArray(String[]::new)));
  }
  private List<String> read(java.sql.Array array) throws SQLException {
    if (array == null) return List.of();
    try {
      Object[] values = (Object[]) array.getArray();
      List<String> result = new ArrayList<>(values.length);
      for (Object value : values) {
        if (!(value instanceof String text)) throw new SQLException("certifications 必须为字符串数组");
        result.add(text);
      }
      return List.copyOf(result);
    } finally { array.free(); }
  }
  @Override public List<String> getNullableResult(ResultSet rs, String column) throws SQLException {
    return read(rs.getArray(column));
  }
  @Override public List<String> getNullableResult(ResultSet rs, int column) throws SQLException {
    return read(rs.getArray(column));
  }
  @Override public List<String> getNullableResult(CallableStatement cs, int column) throws SQLException {
    return read(cs.getArray(column));
  }
}
