# Epic TRIM-1, docs/EPIC.md. HUMAN-OWNED CONTRACT (policy CC-004).
@adminui @TRIM-22
Feature: Sign in and out
  As a client, I want to sign in to the portal with my email and password, and must replace the temporary password.

  Scenario: The portal needs a signed-in user
    When a visitor opens "/admin/keys"
    Then they are sent to the sign-in page

  Scenario: The temporary password must be changed first
    Given a new client signed in with the temporary password
    When they open "/admin/keys"
    Then they are sent to the change-password page

  Scenario Outline: A weak new password is refused: <reason>
    Given a new client signed in with the temporary password
    When they set the new password "<password>"
    Then the new password is refused

    Examples:
      | password      | reason                      |
      | short-pass1   | shorter than 12 characters  |
      | admin123      | the temporary password      |

  Scenario: After the password change the client reaches the keys page
    Given a new client signed in with the temporary password
    When they set the new password "Correct-Horse-42"
    And they open "/admin/keys"
    Then the page status is 200

  Scenario: A wrong password gets one general error
    Given a client account
    When they sign in with the password "wrong-password-1"
    Then they are sent to the sign-in page with an error
    When "nobody@example.test" signs in with the password "wrong-password-1"
    Then they are sent to the sign-in page with an error
    And both sign-in errors look the same

  Scenario: Five failed sign-ins lock the account
    Given a client account
    When they sign in with a wrong password 5 times
    And they sign in with their correct password
    Then they are sent to the sign-in page with an error

  Scenario: Signing out ends the session
    Given a signed-in client
    When they sign out
    And they open "/admin/keys"
    Then they are sent to the sign-in page

  Scenario: Forms need a CSRF token
    Given a signed-in client
    When they generate a key named "no-token" without a CSRF token
    Then the page status is 403

  Scenario: The session cookie is HttpOnly and SameSite=Lax
    Given a client account
    When they sign in with their correct password
    Then the session cookie is HttpOnly
    And the session cookie has SameSite=Lax
