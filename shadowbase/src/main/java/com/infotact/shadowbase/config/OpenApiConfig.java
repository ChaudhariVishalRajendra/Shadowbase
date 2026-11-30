package com.infotact.shadowbase.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.servers.Server;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/**
 * OpenAPI 3.0 / Swagger UI Configuration for ShadowBase.
 * Provides interactive documentation and testing capabilities for all REST endpoints.
 */
@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI shadowbaseOpenAPI() {
        return new OpenAPI()
                .info(new Info()
                        .title("ShadowBase: Zero-Downtime Schema Migration Sandbox API")
                        .description("Comprehensive REST API for the ShadowBase platform. "
                                + "Enables ephemeral MySQL 8.0 sandbox provisioning (via Testcontainers), "
                                + "online schema migration execution, Change Data Capture (CDC via Debezium and Kafka), "
                                + "real-time execution latency benchmarking, and synthetic traffic generation.")
                        .version("v1.0.0")
                        .contact(new Contact()
                                .name("ShadowBase Engineering Team (Infotact Solutions Internship)")
                                .email("dev@shadowbase.infotact.com"))
                        .license(new License()
                                .name("Apache 2.0")
                                .url("https://www.apache.org/licenses/LICENSE-2.0")))
                .servers(List.of(
                        new Server().url("http://localhost:8080").description("Local Spring Boot Development Server")
                ));
    }
}
