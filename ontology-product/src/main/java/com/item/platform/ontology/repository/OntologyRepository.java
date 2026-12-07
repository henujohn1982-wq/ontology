package com.item.platform.ontology.repository;

import com.item.platform.model.LogicalQueryFactResult;
import com.item.platform.model.OntologySchema;
import com.item.platform.ontology.service.Baseservice;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;

import java.io.IOException;
import java.util.List;
import java.util.Map;

@Slf4j
@Repository
public class OntologyRepository  extends  BaseOntologyRepository{
    @Autowired
    private MemoryOntologyRepository memoryOntologyRepository;
    @Autowired
    private Neo4jOntologySchemaRepository neo4jSchemaRepository;
    @Autowired
    private Neo4jOntologyFactRepository neo4jFactRepository;
    private boolean fileDatasource = true;

    public OntologySchema queryAvailableDefinitions(String domain, List<String> roles) {
        try {
//            if(fileDatasource){
                return memoryOntologyRepository.loadOntologySchema(domain,roles);
//            }
//            return neo4jSchemaRepository.queryAvailableDefinitions(domain,roles);
        } catch (IOException e) {
            log.error("加载本体Schema时发生错误，错误信息："+e.getMessage(),e);
        }
        return null;
    }

    /**
     * 查询业务事实
     * @param ontologySchema 本体Schema
     * @param userRoles 用户角色
     * @return 事实对象和关系
     */
    public LogicalQueryFactResult.FactSnapshot loadFactSnapshot(OntologySchema ontologySchema,List<String> userRoles) {
        try {
            if(fileDatasource){
                memoryOntologyRepository.loadFactSnapshot(ontologySchema);
            }
            return neo4jFactRepository.loadFactSnapshotFromNeo4j(ontologySchema);
        } catch (IOException e) {
            log.error("加载本体Fact时发生错误，错误信息："+e.getMessage(),e);
        }
        return null;
    }
    public Map<String, LogicalQueryFactResult.AssembledBusinessObject> findObjects(String objectType, String pkField) {
        try {
            if(fileDatasource){
                List<String> userRoles = List.of("PRODUCTION_SUPERVISOR");
                OntologySchema ontologySchema = memoryOntologyRepository.loadOntologySchema(Baseservice.DEFAULT_DOMAIN,userRoles);
                return memoryOntologyRepository.loadObjectFacts(ontologySchema,objectType,pkField);
            }
            return neo4jFactRepository.loadObjectFactsFromNeo4j(objectType,pkField);
        } catch (Exception e) {
            log.error("加载本体Fact时发生错误，错误信息："+e.getMessage(),e);
        }
        return Map.of();
    }

}
