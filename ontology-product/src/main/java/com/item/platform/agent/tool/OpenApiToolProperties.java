package com.item.platform.agent.tool;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/** 受信任的远程 OpenAPI 工具服务配置。 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "nlp.openapi-tools")
public class OpenApiToolProperties {
    private List<Service> services = new ArrayList<>();

    @Getter
    @Setter
    public static class Service {
        private String code;
        private String apiDocsUrl;
        private String baseUrl;
    }
}
