# Epic TRIM-1, docs/EPIC.md. HUMAN-OWNED CONTRACT (policy CC-004).
@greenfield @TRIM-12
Feature: Choose my own alias
  As a client, I want to choose the code myself, so that people can read and remember the link.

  Background:
    Given a client with a valid sandbox API key

  Scenario: The alias becomes the code
    When the client shortens "https://example.com/x" with alias "my-link_1"
    Then the response status is 201
    And the code is "my-link_1"
    When someone opens "/my-link_1"
    Then the response status is 302

  Scenario: An alias that is already used is refused
    Given the client has shortened "https://example.com/1" with alias "taken-alias"
    When the client shortens "https://example.com/2" with alias "taken-alias"
    Then the response status is 409
    And the response is a problem detail

  Scenario Outline: An invalid alias is refused: <reason>
    When the client shortens "https://example.com/" with alias "<alias>"
    Then the response status is 400

    Examples:
      | alias     | reason        |
      | ab        | too short     |
      | has space | space         |
      | bad/slash | slash         |
      | api       | reserved word |
      | admin     | reserved word |

  Scenario: An alias longer than 32 characters is refused
    When the client shortens "https://example.com/" with an alias of 33 characters
    Then the response status is 400
