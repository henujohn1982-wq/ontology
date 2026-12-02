package com.example.ontology.importer;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "ontology.pipeline")
public class OntologyPipelineProperties {

    private String ontologySchemaFile = "classpath:ontology/ontology-schema.json";
    private String ontologyDataFile = "classpath:ontology/ontology-manufacturing.json";
    private String factsSchemaFile = "classpath:ontology/facts-schema.json";
    private String factsDataFile = "classpath:ontology/facts-manufacturing.json";

    public String getOntologySchemaFile() {
        return ontologySchemaFile;
    }

    public void setOntologySchemaFile(String ontologySchemaFile) {
        this.ontologySchemaFile = ontologySchemaFile;
    }

    public String getOntologyDataFile() {
        return ontologyDataFile;
    }

    public void setOntologyDataFile(String ontologyDataFile) {
        this.ontologyDataFile = ontologyDataFile;
    }

    public String getFactsSchemaFile() {
        return factsSchemaFile;
    }

    public void setFactsSchemaFile(String factsSchemaFile) {
        this.factsSchemaFile = factsSchemaFile;
    }

    public String getFactsDataFile() {
        return factsDataFile;
    }

    public void setFactsDataFile(String factsDataFile) {
        this.factsDataFile = factsDataFile;
    }
}
