package com.example.ontology.manufacturing.service;

import com.example.ontology.manufacturing.repository.BaseOntologyRepository;
import com.example.ontology.manufacturing.repository.Neo4jOntologyFactRepository;
import com.example.ontology.manufacturing.repository.Neo4jOntologySchemaRepository;
import com.example.ontology.model.OntologySchema;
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
