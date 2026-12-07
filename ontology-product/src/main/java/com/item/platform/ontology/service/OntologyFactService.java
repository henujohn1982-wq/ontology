package com.item.platform.ontology.service;

import com.item.platform.model.LogicalQueryFactResult.*;
import com.item.platform.model.OntologySchema;
import com.item.platform.model.ActionReceiptModel.*;
import com.item.platform.model.RuleEvaluationResult;
import com.item.platform.ontology.repository.OntologyRepository;
import com.item.platform.util.CollectionUtils;
import com.item.platform.util.JsonUtils;
import jakarta.annotation.PostConstruct;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 本体事实服务类
 * 垂直业务系统数据的快照
 */
@Slf4j
@Service
@Getter
public class OntologyFactService {
    @Autowired
    private OntologyRepository ontologyRepository;
    private FactSnapshot factSnapshot;
    private final Map<String, Map<String, AssembledBusinessObject>> activeFactStore = new ConcurrentHashMap<>();;
    private List<AssembledLinkRelation> activeVerifiedLinks;
    private final Map<String, ActionExecutionReceipt> receiptStore = new ConcurrentHashMap<>();
    private final Map<String, AssembledBusinessObject>  maintenanceWorkOrderStore = new ConcurrentHashMap<>();

    @PostConstruct
    private  void loadSnapshot(){
        String domain = Baseservice.DEFAULT_DOMAIN;
        List<String> userRoles =List.of("PRODUCTION_SUPERVISOR");
        OntologySchema ontologySchema = ontologyRepository.queryAvailableDefinitions(domain,userRoles);
        factSnapshot = ontologyRepository.loadFactSnapshot(ontologySchema,userRoles);
    }

    /**
     * 加载数据事实
     * @param ontologySchema
     * @param userRoles
     * @return
     */
    public FactSnapshot loadFactSnapshot(OntologySchema ontologySchema,List<String> userRoles) {
        return ontologyRepository.loadFactSnapshot(ontologySchema,userRoles);
    }

    /**
     * 按对象类型和主键查询当前事实快照中的业务对象
     * @param objectType 对象类型
     * @param canonicalId 业务主键
     * @return 业务对象
     */
    public Optional<AssembledBusinessObject> findObject(OntologySchema ontologySchema,String objectType, String canonicalId) {
        if (ontologySchema == null || objectType == null || canonicalId == null) {
            return Optional.empty();
        }
        //TODO 生产系统这段不需要
        if("MaintenanceWorkOrder".equalsIgnoreCase(objectType)){
            return Optional.ofNullable(maintenanceWorkOrderStore.get(canonicalId));
        }
        OntologySchema.ObjectSchema objectSchema = CollectionUtils.safeList(ontologySchema.objects()).stream()
                .filter(objDef -> Objects.equals(objDef.name(), objectType))
                .findFirst()
                .orElse(null);
        if (objectSchema == null) {
            log.warn("未找到对象定义，domain={}, objectType={}", ontologySchema.domain(), objectType);
            return Optional.empty();
        }
        Map<String, AssembledBusinessObject> businessObject = ontologyRepository.findObjects(objectSchema.name(),objectSchema.primaryKey());
        if (businessObject == null) {
            log.warn("查询业务对象失败，返回结果为空，objectType={}, canonicalId={}", objectType, canonicalId);
            return Optional.empty();
        }
        return Optional.ofNullable(businessObject.get(canonicalId));
    }

    /**
     * 优先读取运行时已更新的事实缓存；没有时回退到初始化快照，避免查询时出现空指针
     * @return 事实存储
     */
    private Map<String, Map<String, AssembledBusinessObject>> resolveFactStore() {
        if (!activeFactStore.isEmpty()) {
            return activeFactStore;
        }
        if (factSnapshot != null && factSnapshot.factStore() != null) {
            return factSnapshot.factStore();
        }
        return Map.of();
    }
    public void upsertObject(AssembledBusinessObject obj) {
        if (obj != null && obj.objectType() != null && obj.canonicalId() != null) {
            activeFactStore.computeIfAbsent(obj.objectType(), k -> new ConcurrentHashMap<>())
                    .put(obj.canonicalId(), obj);
        }
    }

    /**
     * 保存回执和回执对象到本体事实库中
     * @param receipt
     */
    public void saveReceipt(ActionExecutionReceipt receipt) {
        if (receipt != null) {
            //TODO 后续需要持久化到数据库
            log.info("保存回执，用于审计、解释和防重放，回执信息：\n {}", JsonUtils.toJson(receipt));
            receiptStore.put(receipt.idempotencyKey(), receipt);//本体运行时事实数据层存一份回执
            BusinessObjectRef businessObjectRef =  receipt.businessObject();
            Map<String, Object> attributes = new HashMap<>();
            attributes.put("status", receipt.executionStatus());
            AssembledBusinessObject businessObject = new AssembledBusinessObject(businessObjectRef.objectType(),
                    businessObjectRef.canonicalId(),attributes,receipt.provenance());

//            AssembledBusinessObject businessObject = new AssembledBusinessObject("MaintenanceWorkOrder",
//                    businessObjectRef.canonicalId(),attributes,receipt.provenance());
            maintenanceWorkOrderStore.put(businessObjectRef.canonicalId(),businessObject);
        }
    }

    public Optional<ActionExecutionReceipt> getReceipt(String actionReceiptId) {
        return Optional.ofNullable(receiptStore.get(actionReceiptId));
    }
    public boolean saveRuleEvaluation(RuleEvaluationResult.RuleEvaluationRecord ruleEvaluationRecord){
        //TODO 后续需要存储到数据库
        log.info("RuleEvaluationRecord :{}",JsonUtils.toJson(ruleEvaluationRecord));
        return true;
    }


}
