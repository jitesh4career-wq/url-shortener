package com.example.urlshortener.security;

import com.example.urlshortener.config.AppProperties;
import java.time.Clock;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationEventPublisher;
import org.springframework.security.authentication.DefaultAuthenticationEventPublisher;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;

/**
 * Three security filter chains. {@code /api/**} stays stateless: the v1a {@code ApiKeyFilter} authenticates it, so the
 * API behaves as before. {@code /admin/**} is the portal: session, form login, CSRF and roles. Everything else
 * (redirects, actuator, error, Swagger, static files) is open and stateless.
 */
@Configuration
public class SecurityConfig {

    @Bean
    @Order(1)
    public SecurityFilterChain apiChain(HttpSecurity http) throws Exception {
        http.securityMatcher("/api/**")
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable())
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll());
        return http.build();
    }

    @Bean
    @Order(2)
    public SecurityFilterChain portalChain(HttpSecurity http, SecurityContextRepository contexts, Clock clock)
            throws Exception {
        http.securityMatcher("/admin/**")
                .securityContext(context -> context.securityContextRepository(contexts))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/admin/login").permitAll()
                        .requestMatchers(HttpMethod.POST, "/admin/guest").permitAll()
                        .requestMatchers("/admin/guest").hasRole("GUEST")
                        .requestMatchers("/admin/clients", "/admin/clients/**").hasRole("ADMIN")
                        .requestMatchers("/admin/keys", "/admin/keys/**", "/admin/password").hasAnyRole("ADMIN", "CLIENT")
                        .anyRequest().authenticated())
                .formLogin(form -> form.loginPage("/admin/login").loginProcessingUrl("/admin/login")
                        .usernameParameter("username").passwordParameter("password")
                        .defaultSuccessUrl("/admin/keys", true).failureUrl("/admin/login?error").permitAll())
                .logout(logout -> logout.logoutUrl("/admin/logout").logoutSuccessUrl("/admin/login?logout")
                        .invalidateHttpSession(true))
                .sessionManagement(session -> session.sessionFixation(fixation -> fixation.changeSessionId()))
                .addFilterBefore(new GuestSessionFilter(clock), AuthorizationFilter.class)
                .addFilterBefore(new MustChangePasswordFilter(), AuthorizationFilter.class);
        return http.build();
    }

    @Bean
    @Order(3)
    public SecurityFilterChain openChain(HttpSecurity http, AppProperties app) throws Exception {
        http.csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable())
                .addFilterBefore(new SandboxDocsFilter("sandbox".equals(app.environment())), AuthorizationFilter.class)
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll());
        return http.build();
    }

    @Bean
    public SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(10);
    }

    @Bean
    public AuthenticationEventPublisher authenticationEventPublisher(ApplicationEventPublisher publisher) {
        return new DefaultAuthenticationEventPublisher(publisher);
    }
}
