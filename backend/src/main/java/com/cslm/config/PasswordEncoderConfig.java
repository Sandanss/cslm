package com.cslm.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * Split out of SecurityConfig: GoogleOAuth2LoginSuccessHandler needs a PasswordEncoder,
 * and SecurityConfig needs GoogleOAuth2LoginSuccessHandler - defining the encoder bean
 * inside SecurityConfig itself made that a circular dependency at startup.
 */
@Configuration
public class PasswordEncoderConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
