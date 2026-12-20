# Epic TRIM-1, docs/EPIC.md. HUMAN-OWNED CONTRACT (policy CC-004).
@adminui @TRIM-25
Feature: Try the API in a sandbox
  As a client, I want to try the API in a sandbox before going live.

  Scenario: The sandbox serves the API description with a Bearer scheme
    When a visitor opens "/v3/api-docs"
    Then the page status is 200
    And the page mentions "bearer"
    And the page mentions "/api/v1/urls"

  Scenario: The sandbox serves Swagger UI
    When a visitor opens "/swagger-ui.html"
    Then the page status is 200 after redirects

  Scenario: The keys page links to the sandbox
    Given a signed-in client
    When they open "/admin/keys"
    Then the page links to "/swagger-ui.html"
