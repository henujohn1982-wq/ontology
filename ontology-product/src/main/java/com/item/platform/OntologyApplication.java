package com.item.platform;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.openfeign.EnableFeignClients;

/** ontology-demo 的 Spring Boot 启动入口。 */
@SpringBootApplication
@EnableFeignClients(basePackages = "com.item.platform")
public class OntologyApplication {
  /** 启动 Spring Boot 应用。 */
  public static void main(String[] args) {
    SpringApplication.run(OntologyApplication.class, args);
  }
}
