package com.seguridadsocial.asistente.config;

import java.security.SecureRandom;
import java.util.HexFormat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.autoconfigure.security.reactive.EndpointRequest;
import org.springframework.boot.actuate.health.HealthEndpoint;
import org.springframework.boot.actuate.info.InfoEndpoint;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.core.userdetails.MapReactiveUserDetailsService;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.header.XFrameOptionsServerHttpHeadersWriter.Mode;
import org.springframework.util.StringUtils;

/**
 * Seguridad minima:
 *
 * <ul>
 *   <li>La API del asistente y la SPA siguen abiertas (uso en red interna, sin sesiones ni
 *       cookies, por eso CSRF esta desactivado).
 *   <li>En Actuator, health e info son publicos (los usan Docker y los balanceadores); metrics,
 *       prometheus y el resto piden autenticacion basica con el usuario de Actuator. Con ese
 *       usuario, health muestra tambien el detalle de cada componente.
 * </ul>
 */
@Configuration
@EnableWebFluxSecurity
public class SeguridadConfig {

    private static final Logger log = LoggerFactory.getLogger(SeguridadConfig.class);
    static final String ROL_ACTUATOR = "ACTUATOR";

    @Bean
    SecurityWebFilterChain filtrosSeguridad(ServerHttpSecurity http) {
        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
                .httpBasic(Customizer.withDefaults())
                // El visor muestra el PDF original en un iframe de la propia aplicacion. El valor por
                // defecto (DENY) lo bloquea y el navegador dice "localhost rechazo la conexion".
                .headers(cabeceras -> cabeceras.frameOptions(marco -> marco.mode(Mode.SAMEORIGIN)))
                .authorizeExchange(reglas -> reglas
                        .matchers(EndpointRequest.to(HealthEndpoint.class, InfoEndpoint.class)).permitAll()
                        .matchers(EndpointRequest.toAnyEndpoint()).hasRole(ROL_ACTUATOR)
                        .anyExchange().permitAll())
                .build();
    }

    @Bean
    MapReactiveUserDetailsService usuariosActuator(
            @Value("${asistente.actuator.usuario:actuator}") String usuario,
            @Value("${asistente.actuator.clave:}") String clave) {
        String efectiva = clave;
        if (!StringUtils.hasText(efectiva)) {
            byte[] aleatorio = new byte[12];
            new SecureRandom().nextBytes(aleatorio);
            efectiva = HexFormat.of().formatHex(aleatorio);
            log.warn("ACTUATOR_PASSWORD no esta definida. Clave temporal para '{}': {}", usuario, efectiva);
        }
        PasswordEncoder encoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();
        return new MapReactiveUserDetailsService(User.withUsername(usuario)
                .password(encoder.encode(efectiva))
                .roles(ROL_ACTUATOR)
                .build());
    }
}
