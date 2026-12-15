package com.item.platform.ontology.action;

import com.item.platform.model.OntologySchema.ActionSchema;
import com.item.platform.ontology.agent.DomainActionHandler;
import com.item.platform.ontology.request.ActionExecuteRequest;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.Map;

@Component
@Order(10)
public class CreateMaintenanceWorkOrderHandler implements DomainActionHandler {

    @Override
    public boolean supports(ActionSchema actionDef) {
        return actionDef != null
                && ("maintenanceWorkOrderCreator".equalsIgnoreCase(actionDef.name())
                || "CreateMaintenanceWorkOrder".equalsIgnoreCase(actionDef.name()));
    }
    @Override
    public  ActionHandlerResult execute(
            ActionSchema actionDef,
            ActionExecuteRequest request,
            Map<String, Object> resolvedParameters
    ){
        // 具体创建维修工单逻辑
        return ActionHandlerResult.ofMessage("维修工单已创建", resolvedParameters);
    }
}
