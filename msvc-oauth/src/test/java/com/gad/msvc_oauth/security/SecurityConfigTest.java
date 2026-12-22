package com.gad.msvc_oauth.security;

import com.gad.msvc_oauth.config.RsaKeyProperties;
import com.gad.msvc_oauth.service.CustomerDetailsService;
import com.gad.msvc_oauth.service.feign.CustomerServiceFeign;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;
import com.nimbusds.jose.jwk.JWKMatcher;
import com.nimbusds.jose.jwk.JWKSelector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SecurityConfigTest {
    private SecurityConfig configuration;
    private RsaKeyProperties keys;

    @BeforeEach
    void setUp() {
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        when(encoder.encode("test-client-secret")).thenReturn("encoded-test-secret");
        keys = mock(RsaKeyProperties.class);
        configuration = new SecurityConfig(encoder, mock(CustomerDetailsService.class),
                mock(CustomerServiceFeign.class), keys);
        ReflectionTestUtils.setField(configuration, "clientSecret", "test-client-secret");
    }

    @Test
    void registersTheExactHttpsCallbackWithoutAddingALocalPort() {
        String callback = "https://api.example.invalid/login/oauth2/code/client-gateway-app";
        ReflectionTestUtils.setField(configuration, "clientRedirectUri", callback);
        var client = configuration.registeredClientRepository().findByClientId("client-gateway-app");
        assertThat(client.getRedirectUris()).containsExactly(callback);
    }

    @Test
    void usesThePublicIssuerInsteadOfThePrivateTaskAddress() {
        ReflectionTestUtils.setField(configuration, "issuer", "https://auth.example.invalid");
        assertThat(configuration.authorizationServerSettings().getIssuer()).isEqualTo("https://auth.example.invalid");
    }

    @Test
    void preservesRequestBasedIssuerWhenNoIssuerWasConfiguredLocally() {
        ReflectionTestUtils.setField(configuration, "issuer", "");
        assertThat(configuration.authorizationServerSettings().getIssuer()).isNull();
    }

    @Test
    void sameSigningKeyKeepsItsIdentifierAcrossTaskRestarts() throws Exception {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application-test.yml"));
        var properties = yaml.getObject();
        when(keys.getPublicKey()).thenReturn(properties.getProperty("rsa.key.public-key"));
        when(keys.getPrivateKey()).thenReturn(properties.getProperty("rsa.key.private-key"));
        JWKSelector selector = new JWKSelector(new JWKMatcher.Builder().build());
        var first = configuration.jwkSource().get(selector, null).getFirst();
        var restarted = configuration.jwkSource().get(selector, null).getFirst();
        assertThat(first.getKeyID()).isNotBlank().isEqualTo(restarted.getKeyID());
    }
}
