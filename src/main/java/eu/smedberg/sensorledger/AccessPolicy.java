package eu.smedberg.sensorledger;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;
import org.springframework.security.oauth2.server.resource.introspection.OAuth2IntrospectionAuthenticatedPrincipal;
import org.springframework.security.oauth2.server.resource.introspection.OpaqueTokenIntrospector;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(proxyBeanMethods = false)
class AccessPolicy {
    @Bean
    SecurityFilterChain routes(HttpSecurity http, OpaqueTokenIntrospector tokens) {
        return http
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .requestCache(cache -> cache.disable())
            // Only bearer headers authenticate this API. Browsers never attach a session cookie.
            .csrf(csrf -> csrf.ignoringRequestMatchers("/v1/readings/**"))
            .authorizeHttpRequests(routes -> routes
                .dispatcherTypeMatchers(jakarta.servlet.DispatcherType.ERROR).permitAll()
                .requestMatchers(HttpMethod.PUT, "/v1/readings/*/*").hasAuthority("ingest")
                .requestMatchers(HttpMethod.GET, "/v1/readings/*/*").hasAuthority("read")
                .anyRequest().denyAll())
            .oauth2ResourceServer(resource -> resource.opaqueToken(token -> token.introspector(tokens)))
            .build();
    }

    @Bean
    OpaqueTokenIntrospector tokens(@Value("${LEDGER_INGEST_TOKEN}") String writer,
                                   @Value("${LEDGER_READ_TOKEN}") String reader) {
        if (!writer.matches("[0-9a-f]{64}") || !reader.matches("[0-9a-f]{64}") || writer.equals(reader)) {
            throw new IllegalStateException("Set two distinct 32-byte tokens in lowercase hexadecimal");
        }
        byte[] writeKey = writer.getBytes(StandardCharsets.US_ASCII);
        byte[] readKey = reader.getBytes(StandardCharsets.US_ASCII);
        return token -> {
            byte[] candidate = token.getBytes(StandardCharsets.UTF_8);
            boolean canWrite = MessageDigest.isEqual(writeKey, candidate);
            boolean canRead = MessageDigest.isEqual(readKey, candidate);
            if (!canWrite && !canRead) {
                throw new BadOpaqueTokenException("Invalid credentials");
            }
            String role = canWrite ? "ingest" : "read";
            return new OAuth2IntrospectionAuthenticatedPrincipal(
                    role, Map.of("sub", role), List.of(new SimpleGrantedAuthority(role)));
        };
    }
}
