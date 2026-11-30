package com.campuspolio.global.config;

import com.campuspolio.global.security.AuthenticatedUser;
import io.swagger.v3.oas.models.OpenAPI;
import org.springdoc.core.utils.SpringDocUtils;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.servers.Server;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

@Configuration
public class SwaggerConfig {

    static {
        // S-04: @AuthenticatedUser 인자는 JWT 쿠키에서 주입되므로 Swagger 파라미터에서 숨김
        // (컨트롤러마다 @Parameter(hidden = true)를 붙이지 않아도 전역 적용)
        SpringDocUtils.getConfig()
                .addAnnotationsToIgnore(AuthenticatedUser.class);
    }

    @Bean
    public OpenAPI campusPolioOpenAPI() {

        OpenAPI openAPI = new OpenAPI();

        openAPI.setServers(
                List.of(
                        new Server()
                                .url("https://api.campuspolio.cloud")
                                .description("Production Server"),

                        new Server()
                                .url("http://localhost:8080")
                                .description("Local Server")
                )
        );

        openAPI.setInfo(
                new Info()
                        .title("CampusPolio API")
                        .description("CampusPolio 백엔드 API 명세서")
                        .version("v1.0.0")
        );

        return openAPI;
    }
}