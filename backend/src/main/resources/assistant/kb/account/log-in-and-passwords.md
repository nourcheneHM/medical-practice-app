---
id: account.log-in-and-passwords
title: Log in, forgotten password and password change
module: account
audience: [visitor, patient, doctor, secretary, admin]
status: implemented
---

# Log in, forgotten password and password change

Everyone logs in on the same page with their e-mail address and password: {{btn.login}}.

## Wrong password and locked account
After 5 failed attempts the account is locked for 15 minutes. The message is the same for a wrong password, an unknown e-mail and a locked account, for security. Wait 15 minutes, or reset your password.

## Forgotten password
Click {{btn.forgot}} on the login page and enter your e-mail address. If an account exists, you receive a link valid for 60 minutes to choose a new password. Resetting the password logs you out of all your devices.

## Change your password
In {{menu.account}}, use {{btn.changePassword}}: enter your current password, then the new one twice (10 to 128 characters, at least one letter and one digit). Your other sessions are closed.

## New staff member
A new staff member receives an e-mail to set their first password (link valid 24 hours). If it has expired, use {{btn.forgot}} with the same e-mail address. The very first administrator must change the temporary password at the first login.

## Session
A session lasts 60 minutes, then you log in again. Closing the browser tab also ends it.
