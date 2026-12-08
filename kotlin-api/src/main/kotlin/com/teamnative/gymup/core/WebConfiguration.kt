package com.teamnative.gymup.core

import org.springframework.context.annotation.Configuration
import org.springframework.beans.factory.annotation.Value
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry
import java.nio.file.Path
import org.springframework.web.servlet.config.annotation.InterceptorRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer

@Configuration
class WebConfiguration(
    private val jwtAuthenticationInterceptor: JwtAuthenticationInterceptor,
    @Value("\${gymup.guide-media-root:/srv/gymup/guide-media}") private val guideMediaRoot: String,
) : WebMvcConfigurer {
    override fun addResourceHandlers(registry: ResourceHandlerRegistry) {
        registry.addResourceHandler("/media/guides/**")
            .addResourceLocations(Path.of(guideMediaRoot).toUri().toString().trimEnd('/') + "/")
            .setCachePeriod(300)
    }

    override fun addInterceptors(registry: InterceptorRegistry) {
        registry.addInterceptor(jwtAuthenticationInterceptor)
            .addPathPatterns("/api/v1/**")
            .excludePathPatterns("/api/v1/health", "/api/v1/auth/dev-token", "/api/v1/auth/register", "/api/v1/auth/login", "/api/v1/auth/refresh", "/api/v1/auth/logout", "/api/v1/photos/*/download")
    }
}
