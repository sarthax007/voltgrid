package com.ev.charging.services.station.config;

import com.ev.charging.services.station.security.StationJwtFilter;
import com.ev.charging.services.station.security.StationSecurityErrorHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableMethodSecurity
public class StationSecurityConfig {

    @Bean
    public SecurityFilterChain stationSecurityFilterChain(
            HttpSecurity http,
            StationJwtFilter jwtFilter,
            StationSecurityErrorHandler errorHandler) throws Exception {
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(errorHandler)
                        .accessDeniedHandler(errorHandler))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(
                                "/actuator/health",
                                "/actuator/info",
                                "/actuator/metrics",
                                "/actuator/metrics/**",
                                "/actuator/prometheus")
                        .permitAll()
                        .requestMatchers(
                                HttpMethod.GET,
                                "/v1/stations/**",
                                "/api/v1/stations/**",
                                "/v1/operators/**",
                                "/v1/tariffs/**")
                        .permitAll()
                        .requestMatchers("/v1/operators/**", "/v1/stations/**", "/v1/chargers/**", "/v1/tariffs/**")
                        .hasAnyRole("OPERATOR", "ADMIN")
                        .anyRequest().authenticated())
                .addFilterBefore(jwtFilter, UsernamePasswordAuthenticationFilter.class)
                .build();
    }
}
