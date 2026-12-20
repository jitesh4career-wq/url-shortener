# Epic TRIM-1, docs/EPIC.md. HUMAN-OWNED CONTRACT (policy CC-004).
@adminui @TRIM-21
Feature: The admin creates client accounts
  As the TrimMe admin, I want to create an account for each client team, so that only known teams get API keys.

  Scenario: The admin creates a client, who signs in with the temporary password
    Given the admin is signed in
    When the admin creates a client "Shop team" with email "shop@example.test"
    Then the page lists the client "shop@example.test"
    When "shop@example.test" signs in with the temporary password
    Then they are sent to the change-password page

  Scenario: A client cannot open the admin pages
    Given a signed-in client
    When they open "/admin/clients"
    Then the page status is 403

  Scenario: A disabled client's keys stop working
    Given a signed-in client with an API key
    And the key can create a short link
    When the admin disables that client
    Then the key is refused with 401
