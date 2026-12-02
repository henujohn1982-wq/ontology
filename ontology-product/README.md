# ontology-demo

基于附件《本体结构定义与运行时步骤》的 Spring Boot 可运行示例。Case：生产负责人收到 MES 的 E018 故障事件，识别受影响未完成订单，调整排产，并提交维修方案。

## 运行

```bash
cd ontology-demo
mvn spring-boot:run
# 另开终端
bash examples/demo.sh
```

也可执行 `mvn -DskipTests package && java -jar target/ontology-demo-1.0.0.jar`，或使用 `docker build -t ontology-demo . && docker run -p 8080:8080 ontology-demo`。

## API

- `GET /api/ontology`：读取对象、属性、关系、规则、Action 元数据（需 `X-Actor-Id: leader-l03`）。
- `GET /api/objects`：读取当前本体实例图。
- `POST /api/events/mes`：MES 接入并接收故障事件（需 `X-Actor-Id: mes-demo`）。
- `POST /api/query`：提交受校验的逻辑查询 DSL。
- `GET /api/equipment/E018/impact`：运行 `EquipmentOutageImpact` 并返回规则证据。
- `GET /api/equipment/E018/proposal`：返回排产和报修方案预览。
- `POST /api/actions`：执行 `AdjustProductionPlan`、`CreateMaintenanceWorkOrder` 或组合的 `ResolveEquipmentFailure`。
- `GET /api/audit`：读取审计回执。

请求样例在 `examples/`。所有写动作执行最新状态复核、权限/资质校验、事件一致性校验，并以 `X-Actor-Id + idempotencyKey` 保证幂等；失败发生在预检查阶段，不会产生部分排产或工单写入。

## 本例数据

E018 在 L03 产线故障；O204（生产中）和 O205（排产中）受影响，O206（已完成）被规则排除；M007 在岗且具备 E018 资质。预计 14:00 恢复后，O204 顺延到 14:00，O205 顺延到 16:00，创建 MW105 并指派张工。

附件只定义了 `CreateMaintenanceWorkOrder`。本工程增加 `AdjustProductionPlan` 与组合 Action `ResolveEquipmentFailure`，扩展规则 `RecoveryReschedule`，用于覆盖用户要求的“调整生产计划”；扩展内容在 `src/main/resources/ontology.json` 中标记为 `extension: true`。

## 验证

`mvn clean verify` 使用 JDK 21 编译、运行测试并生成可执行 JAR。测试覆盖完整故障流程、幂等重放、权限、DSL 校验、Neo4j 映射及 LLM 响应解析。

## 本体实例数据

`RuntimeService` 在请求期间通过 MyBatis Mapper 和 Neo4j JDBC 查询设备、生产订单、维修人员、故障事件和维修工单。连接配置支持以下环境变量：

```bash
export NEO4J_JDBC_URL="jdbc:neo4j://localhost:7687/neo4j?enableSQLTranslation=false"
export NEO4J_USERNAME=neo4j
export NEO4J_PASSWORD=你的密码
export NEO4J_DATABASE=neo4j # 未设置 JDBC URL 时用于默认 URL 的数据库名
```

数据库节点标签与属性应与实例 JSON 一致：`Equipment`、`ProductionOrder`、`MaintenanceEngineer`、`FaultEvent`、`MaintenanceWorkOrder`。关联既支持节点 ID 属性，也支持 `ProductionOrder-[:usesEquipment]->Equipment-[:belongsToProductionLine]->ProductionLine` 关系。维修资质兼容 `certifications` 与 `certification` 字符串数组；`active` 支持原生布尔属性及 `true/false`、`1/0` 字符串。时间字段支持 ISO-8601 字符串或 Neo4j 带时区的 `datetime`。查询结果按各类型 ID 排序。连接或数据转换错误在访问数据库的请求中返回。

E018 工作流使用代码中的模拟故障事件，并从 Neo4j 查询对应的两项 `ActionExecution`。预览返回事件字段和动作参数，人工确认后才登记缺失的模拟事件、更新设备状态、调整订单排产和创建维修工单。

`POST /api/workflows/preview` 返回 `planId`、`confirmation`、`dag` 和 30 分钟的有效期；确认请求为 `POST /api/case/execute`，请求体 `{"planId":"返回的编号","confirmed":true}`。后端使用保存的计划，拒绝未确认、已过期或被篡改的请求。`DELETE /api/case/plans/{planId}` 取消待确认计划。重复确认返回原执行回执，业务步骤失败会回滚本次 Neo4j 事务，LLM 说明生成失败也会保留真实业务执行回执。

两个 `ActionExecution` 都需设置对应的 `eventId`、`equipmentId`、动作名（`action` 或 `actionName`）和 `idempotencyKey`。维修动作还需设置 `productionOrderId`、`assigneeId`、`reason` 和 `repairPlan`，维修方案也可来自 `createsWorkOrder` 关联的节点。

故障上报写入故障事件并更新设备状态，确认执行后将订单调整和工单持久化到 Neo4j。待确认计划、动作幂等回执和审计记录保存在当前进程中。API 测试使用支持回滚的 Mapper 测试数据，`DatasourceMapperTest` 使用 MyBatis XML 和模拟 JDBC ResultSet 验证对象映射。

依赖为 `org.mybatis.spring.boot:mybatis-spring-boot-starter:3.0.5` 和 `org.neo4j:neo4j-jdbc:6.1.5`。JDBC URL 配置在 `spring.datasource`，原来的 `spring.neo4j` / `NEO4J_URI` 不再用于该加载路径。URL 必须使用 `jdbc:neo4j://...` 格式；XML 中直接执行 Cypher，不启用 SQL 翻译。驱动要求 Java 17+、Neo4j 5.5+（[官方 JDBC 文档](https://neo4j.com/docs/jdbc-manual/current/)）。

查询入口为 `mapper/DatasourceMapper.java`，Cypher 和构造参数映射位于 `resources/mapper/DatasourceMapper.xml`。 `DataSourceService` 提供按需查询和写入事务。

完整的静态实例数据（导入参考）位于 `src/main/resources/ontology-instances.json`，同时提供 `examples/ontology-instances.json` 便于调试和导入。文件包含对象实例、关系实例、MES 事件、规则事实、Action 请求与执行结果、审计记录。


## JDK 21

Maven、IDE 和 Docker 使用 JDK 21。可通过 `mvn -v` 确认 Maven 使用的 JDK。

## 工作流创建与运行

“LLM Case 理解”页面包含两个 Tab：

1. **工作流创建**：在对话输入框描述业务需求，点击“方案预案”，自动先执行 Supervisor 分析生成 DAG，再运行 DAG 生成建议方案。结果分别展示在“DAG 执行计划”和“建议方案”中。该步骤在隔离的运行数据中执行 DAG，生成预览方案，不接收故障事件或执行业务动作。填写模板名称并点击“保存模板”后，自动切换到“工作流运行”，展示新增记录。
2. **工作流运行**：点击已保存模板的“运行”，直接使用模板 DAG 重新读取当前数据、生成方案和人工确认区，不再调用 Supervisor 重新规划。核对模拟故障事件、排产变化和维修方案并勾选确认后，再更新设备状态、调整排产和创建维修工单。取消只取消本次待确认执行，保留模板。

模板默认保存到 `data/workflow-templates.json`，服务重启后仍保留；可通过 `WORKFLOW_TEMPLATES_FILE` 修改保存位置。模板保存意图和 DAG，不保存已经批准的事件或过期方案，每次运行都生成新的待确认计划。当前运行状态标签属于本次页面会话，已提交的业务变更保存在 Neo4j 中。

新增接口：

- `POST /api/workflows/draft`：请求 `{"intent":"业务需求"}`，生成 DAG。
- `POST /api/workflows/preview`：请求 `{"intent":"业务需求","dag":{...}}`，运行 DAG 并生成预览方案及待确认计划。
- `POST /api/workflows/templates`：请求 `{"name":"模板名称","planId":"预览返回的编号"}`，保存服务端已运行的 DAG。
- `GET /api/workflows/templates`：查询当前调用者的模板记录。
- `POST /api/workflows/templates/{id}/run`：运行保存的 DAG，返回新的 `planId` 及人工确认内容。
- `POST /api/case/execute`：请求 `{"planId":"本次运行返回的编号","confirmed":true}`，在人工确认后执行业务动作。

## LLM Case 方案生成

页面依次调用 `/api/workflows/draft` 和 `/api/workflows/preview` 生成 DAG 和方案，模板运行后人工确认再调用 `/api/case/execute` 执行，并根据实际回执调用 LLM 生成中文说明。

```bash
export OPENAI_API_KEY=你的密钥
export OPENAI_MODEL=gpt-4o-mini
# 可选：兼容网关或私有部署
export OPENAI_BASE_URL=https://api.openai.com/v1
```

未配置密钥时接口返回 `503`，页面会显示明确错误，不会伪造静态 LLM 结果。
