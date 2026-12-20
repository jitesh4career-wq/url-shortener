# Epic TRIM-1, docs/EPIC.md. HUMAN-OWNED CONTRACT (policy CC-004).
@greenfield @TRIM-15
Feature: Delete a link
  As a support engineer, I want to delete a wrong or harmful link, so that nobody is sent to it any more.

  Background:
    Given a client with a valid sandbox API key

  Scenario: A deleted link is gone for redirects and details
    Given the client has shortened "https://example.com/remove-me"
    When the client deletes the short link
    Then the response status is 204
    When someone opens the short link
    Then the response status is 410
    And the response is a problem detail
    When the client reads the link details
    Then the response status is 410

  Scenario: A deleted link stops redirecting even if it was cached
    Given the client has shortened "https://example.com/cached"
    And someone opens the short link 2 times
    When the client deletes the short link
    Then the response status is 204
    When someone opens the short link
    Then the response status is 410

  Scenario: Deleting an unknown code is not found
    When the client deletes code "Zz9Zz9Z"
    Then the response status is 404
