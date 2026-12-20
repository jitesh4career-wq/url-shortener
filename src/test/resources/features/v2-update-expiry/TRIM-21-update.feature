# Epic TRIM-1, docs/EPIC.md. HUMAN-OWNED CONTRACT (policy CC-004).
@brownfield @TRIM-21
Feature: Change where a link points
  As a client, I want to change the target of a short link, so that I can fix a mistake without reprinting.

  Background:
    Given a client with a valid sandbox API key

  Scenario: The next click goes to the new target, even if the old one was cached
    Given the client has shortened "https://example.com/old"
    And the short link has been opened
    When the client changes the target to "https://example.com/new"
    Then the response status is 200
    And the code is unchanged
    And the response field "url" is "https://example.com/new"
    When someone opens the short link
    Then the Location header is "https://example.com/new"

  Scenario: An invalid new target is refused
    Given the client has shortened "https://example.com/keep"
    When the client changes the target to "javascript:alert(1)"
    Then the response status is 400
    And the response is a problem detail

  Scenario: Changing an unknown code is not found
    When the client changes the target of code "Zz9Zz9Z" to "https://example.com/"
    Then the response status is 404
