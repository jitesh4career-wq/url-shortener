# Epic TRIM-1, docs/EPIC.md. HUMAN-OWNED CONTRACT (policy CC-004).
@adminui @TRIM-24
Feature: Renew and revoke API keys
  As a client, I want to renew a key without breaking my integration, and revoke a leaked key at once.

  Scenario: Renewing gives a new key, and the old key keeps working during the overlap
    Given a signed-in client with an API key named "orders"
    When they renew the key "orders"
    Then the page shows the new key once
    And the new key can create a short link
    And the old key can still create a short link

  Scenario: A revoked key stops working at once
    Given a signed-in client with an API key named "leaked"
    When they revoke the key "leaked"
    Then the key is refused with 401
    When they open "/admin/keys"
    Then the page lists the key "leaked" as "revoked"

  Scenario: A client cannot revoke another client's key
    Given a signed-in client with an API key named "theirs"
    And another signed-in client
    When the other client tries to revoke the key "theirs"
    Then the page status is 404
    And the key can create a short link
