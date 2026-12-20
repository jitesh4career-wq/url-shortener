# Epic TRIM-1, docs/EPIC.md. HUMAN-OWNED CONTRACT (policy CC-004).
@adminui @TRIM-23
Feature: Generate an API key
  As a client, I want to generate an API key, see it only once, and copy or download it.

  Scenario: A new key is shown once and works on the API
    Given a signed-in client
    When they generate a key named "checkout"
    Then the page shows the new key once
    And the page offers Copy and Download for "trimme-checkout.env"
    And the key can create a short link
    When they open "/admin/keys"
    Then the page lists the key "checkout" as "active"
    And the page does not show the full key

  Scenario: A client sees only their own keys
    Given a signed-in client with an API key named "mine"
    And another signed-in client
    When the other client opens "/admin/keys"
    Then the page does not list the key "mine"
