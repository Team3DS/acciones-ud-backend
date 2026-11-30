package co.edu.udistrital.acciones.m11reportes.infrastructure.config;

import co.edu.udistrital.acciones.m11reportes.infrastructure.security.CurrentUserGuard;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.*;

@Configuration
public class ReportMvcConfiguration implements WebMvcConfigurer {
    private final CurrentUserGuard currentUser;
    public ReportMvcConfiguration(CurrentUserGuard currentUser){this.currentUser=currentUser;}
    @Override public void addInterceptors(InterceptorRegistry registry){registry.addInterceptor(currentUser).addPathPatterns("/api/v1/reports/**","/api/v1/directivo/**");}
}
