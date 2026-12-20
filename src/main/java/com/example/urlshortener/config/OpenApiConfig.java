package com.example.urlshortener.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** API description for the Swagger sandbox, with the Bearer API key scheme. Served only in the sandbox. */
@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI trimmeOpenApi() {
        return new OpenAPI()
                .info(new Info().title("TrimMe Link API").version("v1")
                        .description("Sandbox: use a tm_test_ key from the portal (or a guest key) with the Authorize button."))
                .components(new Components().addSecuritySchemes("bearerAuth", new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP).scheme("bearer").description("TrimMe API key")))
                .addSecurityItem(new SecurityRequirement().addList("bearerAuth"));
    }
}
