package com.item.platform.ontology.repository;

import com.item.platform.model.LogicalQueryFactResult;
import com.item.platform.model.OntologySchema;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;

import java.io.IOException;
import java.util.List;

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
            if(fileDatasource){
                return memoryOntologyRepository.loadOntologySchema(domain,roles);
            }
            return neo4jSchemaRepository.queryAvailableDefinitions(domain,roles);
        } catch (IOException e) {
            log.error("加载本体Schema时发生错误，错误信息："+e.getMessage(),e);
        }
        return null;
    }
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

}
