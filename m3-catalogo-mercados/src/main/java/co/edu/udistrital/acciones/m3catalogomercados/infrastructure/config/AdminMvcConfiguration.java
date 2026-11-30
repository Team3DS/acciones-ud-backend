package co.edu.udistrital.acciones.m3catalogomercados.infrastructure.config;

import co.edu.udistrital.acciones.m3catalogomercados.infrastructure.security.CurrentAdministratorGuard;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class AdminMvcConfiguration implements WebMvcConfigurer {
    private final CurrentAdministratorGuard administrator;
    public AdminMvcConfiguration(CurrentAdministratorGuard administrator){this.administrator=administrator;}
    @Override public void addInterceptors(InterceptorRegistry registry){registry.addInterceptor(administrator).addPathPatterns("/api/v1/**");}
}
