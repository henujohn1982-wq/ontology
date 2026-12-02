package com.example.ontology.mapper.type;

import java.sql.*;
import org.apache.ibatis.type.*;

/** 兼容 Neo4j 原生布尔属性，以及导入数据中的 true/false、1/0 字符串。 */
@MappedTypes(Boolean.class)
@MappedJdbcTypes(value = {JdbcType.BOOLEAN, JdbcType.VARCHAR}, includeNullJdbcType = true)
public class Neo4jBooleanTypeHandler extends BaseTypeHandler<Boolean> {
  @Override public void setNonNullParameter(PreparedStatement ps, int i, Boolean value, JdbcType type)
      throws SQLException { ps.setBoolean(i, value); }

  private Boolean parse(String value) throws SQLException {
    if (value != null) {
      return switch (value.trim().toLowerCase(java.util.Locale.ROOT)) {
        case "true", "1" -> true;
        case "false", "0" -> false;
        default -> throw new SQLException("MaintenanceEngineer.active 必须为布尔值或 true/false、1/0 字符串");
      };
    }
    throw new SQLException("MaintenanceEngineer.active 不能为空");
  }

  @Override public Boolean getNullableResult(ResultSet rs, String column) throws SQLException {
    return parse(rs.getString(column));
  }
  @Override public Boolean getNullableResult(ResultSet rs, int column) throws SQLException {
    return parse(rs.getString(column));
  }
  @Override public Boolean getNullableResult(CallableStatement cs, int column) throws SQLException {
    return parse(cs.getString(column));
  }
}
