# Epic TRIM-1, docs/EPIC.md. HUMAN-OWNED CONTRACT (policy CC-004).
@brownfield @TRIM-22
Feature: Links that expire
  As a client, I want a link to stop working after the campaign ends.

  Background:
    Given a client with a valid sandbox API key

  Scenario: An expired link is gone, even if it was cached
    Given the client has shortened "https://example.com/soon" with an expiry of 1 second
    Then the response contains the field "expiresAt"
    When someone opens the short link
    Then the response status is 302
    When 1 second passes
    And someone opens the short link
    Then the response status is 410

  Scenario: A non-positive expiry is refused
    When the client shortens "https://example.com/" with an expiry of 0 seconds
    Then the response status is 400
