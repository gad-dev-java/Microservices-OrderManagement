package com.gad.msvc_customer.config;

import tools.jackson.databind.json.JsonMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AppConfig {
    @Bean
    public JsonMapper objectMapper(){
        return JsonMapper.builder().findAndAddModules().build();
    }
}
