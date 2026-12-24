package com.gad.msvc_oauth;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.web.csrf.CsrfToken;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.instanceOf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

@SpringBootTest(properties = "management.tracing.export.enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles({"test", "observability-local"})
@Import(RedisTestConfiguration.class)
class LocalMetricsSecurityConfigTest {
    @Autowired private MockMvc mvc;

    @Test
    void permitsOnlyReadingLocalMetrics() throws Exception {
        mvc.perform(get("/actuator/prometheus")).andExpect(status().isOk())
                .andExpect(content().string(containsString("jvm_memory_used_bytes")))
                .andExpect(content().string(containsString("application=\"msvc-oauth\"")))
                .andExpect(request().attribute(CsrfToken.class.getName(), instanceOf(CsrfToken.class)));
        mvc.perform(post("/actuator/prometheus")).andExpect(status().isForbidden());
        mvc.perform(post("/actuator/prometheus").with(csrf())).andExpect(status().isForbidden());
    }

    @Test
    void keepsOtherActuatorEndpointsProtected() throws Exception {
        mvc.perform(get("/actuator/env")).andExpect(status().is3xxRedirection());
    }

    @Test
    void keepsTokenEndpointAuthentication() throws Exception {
        mvc.perform(post("/oauth2/token")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .accept(MediaType.APPLICATION_JSON)
                        .with(httpBasic("missing-client", "invalid"))
                        .param("grant_type", "authorization_code"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void keepsDiscoveryMetadataAvailable() throws Exception {
        mvc.perform(get("/.well-known/openid-configuration"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.issuer").isNotEmpty());
    }
}
