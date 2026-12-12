# Security

FinCore is a personal learning project and has not been deployed or audited. Do not use it to hold real money.

## Reporting a vulnerability

Please do not open a public issue. Use GitHub's private reporting instead: open the **Security** tab of this repository and choose **Report a vulnerability**. Say what you found, how to reproduce it, and which version (commit) you tested.

## What is in scope

The code in this repository: authentication, rate limiting, the money-movement paths, and the database permissions. Known and accepted gaps are listed in [`docs/decisions.md`](docs/decisions.md) (decision 0012), so check there before reporting one of those.

## Supported versions

Only the latest commit on `main`.
