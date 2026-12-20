# Epic TRIM-1, docs/EPIC.md. HUMAN-OWNED CONTRACT (policy CC-004).
@greenfield @TRIM-14
Feature: See link details
  As a client, I want to see my link's details and how many times it was clicked.

  Background:
    Given a client with a valid sandbox API key

  Scenario: Details include every click so far
    Given the client has shortened "https://example.net/count"
    And someone opens the short link 2 times
    When the client reads the link details
    Then the response status is 200
    And the response field "url" is "https://example.net/count"
    And the response field "clickCount" is "2"
    And the response contains the field "createdAt"

  Scenario: Details of an unknown code are not found
    When the client reads the details of code "Zz9Zz9Z"
    Then the response status is 404
