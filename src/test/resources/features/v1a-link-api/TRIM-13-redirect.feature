# Epic TRIM-1, docs/EPIC.md. HUMAN-OWNED CONTRACT (policy CC-004).
@greenfield @TRIM-13
Feature: Follow a short link
  As a customer, I want a short link to take me to the right page, without logging in.

  Scenario: A short link redirects to the original link, without an API key
    Given a client with a valid sandbox API key
    And the client has shortened "https://example.org/target"
    When someone opens the short link
    Then the response status is 302
    And the Location header is "https://example.org/target"

  Scenario: An unknown code is not found
    When someone opens "/Zz9Zz9Z"
    Then the response status is 404
    And the response is a problem detail
    And the response shows no internal details
