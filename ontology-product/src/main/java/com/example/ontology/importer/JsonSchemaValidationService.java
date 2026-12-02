package com.example.ontology.importer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class JsonSchemaValidationService {

    private final ObjectMapper objectMapper;
    private final ResourceLoader resourceLoader;

    public JsonNode loadAndValidate(String targetName, String schemaLocation, String dataLocation) throws IOException {
        JsonNode schemaNode = readJsonNode(schemaLocation);
        JsonNode dataNode = readJsonNode(dataLocation);
        validateNode(targetName, schemaNode, dataNode);
        return dataNode;
    }

    public void validateNode(String targetName, JsonNode schemaNode, JsonNode dataNode) {
        JsonSchemaFactory factory = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012);
        JsonSchema schema = factory.getSchema(schemaNode);
        Set<ValidationMessage> messages = schema.validate(dataNode);

        if (!messages.isEmpty()) {
            List<String> errorDetails = messages.stream()
                    .map(ValidationMessage::getMessage)
                    .toList();
            throw new SchemaValidationException(targetName, errorDetails);
        }
    }

    public JsonNode readJsonNode(String location) throws IOException {
        Resource resource = resourceLoader.getResource(location);
        if (!resource.exists()) {
            throw new IOException("资源文件不存在: " + location);
        }
        try (InputStream is = resource.getInputStream()) {
            return objectMapper.readTree(is);
        }
    }
}
