# Epic TRIM-1, docs/EPIC.md. HUMAN-OWNED CONTRACT (policy CC-004).
@greenfield @TRIM-11
Feature: Create a short link
  As a client, I want to turn a long link into a short one, so that it fits anywhere and looks clean.

  Background:
    Given a client with a valid sandbox API key

  Scenario: A valid link gets a short link
    When the client shortens "https://example.com/a?b=1"
    Then the response status is 201
    And the code has 7 letters or digits
    And the short URL ends with the code
    And the Location header ends with the code
    And the response field "url" is "https://example.com/a?b=1"
    And the response contains the field "createdAt"

  Scenario: Different links get different codes
    Given the client has shortened "https://a.example"
    And the client has shortened "https://b.example"
    Then the two short links have different codes
