package com.example.ontology.mapper.type;

import java.sql.*;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import org.apache.ibatis.type.*;

/** Cypher toString(datetime) 支持偏移量及命名时区，避免 JDBC 默认时区转换。 */
@MappedTypes(Instant.class)
@MappedJdbcTypes(value = JdbcType.VARCHAR, includeNullJdbcType = true)
public class Neo4jInstantTypeHandler extends BaseTypeHandler<Instant> {
  @Override public void setNonNullParameter(PreparedStatement ps, int i, Instant value, JdbcType type)
      throws SQLException { ps.setString(i, value.toString()); }
  private Instant parse(String value) {
    return value == null ? null : Instant.from(DateTimeFormatter.ISO_DATE_TIME.parse(value));
  }
  @Override public Instant getNullableResult(ResultSet rs, String column) throws SQLException {
    return parse(rs.getString(column));
  }
  @Override public Instant getNullableResult(ResultSet rs, int column) throws SQLException {
    return parse(rs.getString(column));
  }
  @Override public Instant getNullableResult(CallableStatement cs, int column) throws SQLException {
    return parse(cs.getString(column));
  }
}
