package com.item.platform.ontology.service;

import com.item.platform.ontology.repository.BaseOntologyRepository;
import com.item.platform.ontology.repository.Neo4jOntologyFactRepository;
import com.item.platform.ontology.repository.Neo4jOntologySchemaRepository;
import com.item.platform.model.OntologySchema;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;

@Slf4j
@Service
public class OntologyQueryService {
    @Autowired
    private OntologyLLMQueryService ontologyLLMQueryService;

    @Autowired
    private Neo4jOntologySchemaRepository ontologySchemaRepository;

    @Autowired
    private Neo4jOntologyFactRepository ontologyFactRepository;
    public OntologySchema queryAvailableDefinitions(String domain, List<String> roles) {
        return ontologySchemaRepository.queryAvailableDefinitions(domain,roles);
    }
    public BaseOntologyRepository.FactSnapshot loadFactSnapshotFromNeo4j(OntologySchema ontologySchema) {
        return ontologyFactRepository.loadFactSnapshotFromNeo4j(ontologySchema);
    }


}
