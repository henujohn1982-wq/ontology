package com.item.platform.ontology.Agent;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.item.platform.model.ActionReceiptModel.BusinessObjectRef;
import com.item.platform.model.OntologySchema.ActionSchema;
import com.item.platform.ontology.request.ActionExecuteRequest;

import java.util.Map;

/**
 * 领域动作处理器接口：负责执行经过第五步重新核验并放行的本体 Action。
 * 各具体业务动作（如创建维修工单、派单、锁单等）实现该接口并注册为 Spring Bean。
 */
public interface DomainActionHandler {

    /**
     * 判断当前处理器是否支持执行指定的 ActionDef。
     * 建议优先比对 {@code actionDef.handlerKeyOrDefault()} 或 {@code actionDef.name()}。
     */
    boolean supports(ActionSchema actionDef);

    /**
     * 执行领域动作。
     *
     * @param actionDef         本体中注册的 Action 元数据定义
     * @param request           携带操作人、审批状态、幂等键与第四步溯源依据的执行请求上下文
     * @param resolvedParameters 经过参数绑定、类型转换与校验后的最终执行参数映射
     * @return 动作执行结果（包含新建/更新对象引用、输出属性与可读说明）
     */
    ActionHandlerResult execute(
            ActionSchema actionDef,
            ActionExecuteRequest request,
            Map<String, Object> resolvedParameters
    );

    /**
     * 可选钩子：当动作执行发生异常需要回滚或补偿时调用（默认空实现）。
     */
    default void compensate(
            ActionSchema actionDef,
            ActionExecuteRequest request,
            Map<String, Object> resolvedParameters,
            Throwable cause
    ) {
        // 默认无补偿逻辑，按需覆盖
    }
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ActionHandlerResult(
            BusinessObjectRef businessObject,
            Map<String, Object> outputs,
            String message
    ) {
        public ActionHandlerResult {
            outputs = (outputs != null) ? Map.copyOf(outputs) : Map.of();
        }

        public static ActionHandlerResult ofCreated(
                BusinessObjectRef businessObject,
                Map<String, Object> outputs,
                String message
        ) {
            return new ActionHandlerResult(businessObject, outputs, message);
        }

        public static ActionHandlerResult ofMessage(String message, Map<String, Object> outputs) {
            return new ActionHandlerResult(null, outputs, message);
        }
    }
}
