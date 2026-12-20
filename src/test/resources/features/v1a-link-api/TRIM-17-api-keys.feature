# Epic TRIM-1, docs/EPIC.md. HUMAN-OWNED CONTRACT (policy CC-004).
@greenfield @TRIM-17
Feature: Only clients with an API key can manage links
  As the company, I want only known client teams to create and manage links.

  Scenario: Calls without an API key are refused
    Given a client with a valid sandbox API key
    And the client has shortened "https://example.com/secure"
    And a caller without an API key
    When the client shortens "https://example.com/x"
    Then the response status is 401
    And the response is a problem detail
    When the client reads the link details
    Then the response status is 401
    When the client deletes the short link
    Then the response status is 401

  Scenario: An unknown API key is refused
    Given a caller with the API key "tm_test_ThisKeyDoesNotExist00000000000"
    When the client shortens "https://example.com/x"
    Then the response status is 401

  Scenario: A live key is refused in the sandbox
    Given a caller with the API key "tm_live_AcceptanceTestKey000000000000000"
    When the client shortens "https://example.com/x"
    Then the response status is 401

  Scenario: Opening a short link needs no API key
    Given a client with a valid sandbox API key
    And the client has shortened "https://example.com/public"
    When someone opens the short link
    Then the response status is 302
    And the Location header is "https://example.com/public"
