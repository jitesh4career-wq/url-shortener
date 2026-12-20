# Epic TRIM-1, docs/EPIC.md. HUMAN-OWNED CONTRACT (policy CC-004).
@greenfield @TRIM-16
Feature: Clear errors and safe links
  As a client developer, I want clear, consistent errors, and as the company we want no harmful links.

  Background:
    Given a client with a valid sandbox API key

  Scenario Outline: An unsafe or malformed link is refused: <reason>
    When the client shortens "<url>"
    Then the response status is 400
    And the response is a problem detail

    Examples:
      | url                    | reason           |
      | not a url              | malformed        |
      | ftp://example.com/file | other scheme     |
      | javascript:alert(1)    | script scheme    |
      |                        | empty            |

  Scenario: A link longer than 2048 characters is refused
    When the client shortens a URL of 2100 characters
    Then the response status is 400

  Scenario: A link to TrimMe itself is refused, so short links cannot loop
    Given the client has shortened "https://example.com/landing"
    When the client shortens that short link
    Then the response status is 400
    And the response is a problem detail
