package com.example.urlshortener.acceptance;

import org.junit.platform.suite.api.ConfigurationParameter;
import org.junit.platform.suite.api.IncludeEngines;
import org.junit.platform.suite.api.SelectPackages;
import org.junit.platform.suite.api.Suite;

/**
 * Runs the acceptance scenarios in {@code src/test/resources/features}. HUMAN-OWNED CONTRACT (policy CC-004).
 *
 * <p>Gherkin tags become JUnit tags, so the Maven profile selects scenarios by release:
 * {@code ./mvnw verify -Pacceptance -Dacceptance.groups=greenfield} (or {@code greenfield,adminui,brownfield}).
 * The normal build excludes these tags, so no scenario runs there.
 *
 * <p>Reports: {@code target/cucumber-reports/acceptance.html} (readable), {@code .json} and {@code .xml}.
 */
@Suite(failIfNoTests = false)
@IncludeEngines("cucumber")
@SelectPackages("features")
@ConfigurationParameter(key = "cucumber.glue", value = "com.example.urlshortener.acceptance")
@ConfigurationParameter(key = "cucumber.plugin", value = "summary, html:target/cucumber-reports/acceptance.html, "
        + "json:target/cucumber-reports/acceptance.json, junit:target/cucumber-reports/acceptance.xml")
@ConfigurationParameter(key = "cucumber.publish.quiet", value = "true")
class CucumberAcceptanceTest {
}
