package com.example.urlshortener.acceptance;

import io.cucumber.spring.CucumberContextConfiguration;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Starts the whole application on a random port for the acceptance scenarios. HUMAN-OWNED CONTRACT (CC-004).
 */
@CucumberContextConfiguration
@SpringBootTest(classes = com.example.urlshortener.UrlShortenerApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CucumberSpringConfiguration {
}
