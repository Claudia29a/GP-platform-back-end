# CareBridge – Architecture Decision Records

CareBridge - Online GP Consultation Platform · Author: Cretu Claudia · Program: Semester 7 Open Learning

This document records every architecture decision for CareBridge: what was decided, which options were considered, and why. It is the companion to the Software Architecture Document v3 (`docs/software-architecture-document.md`), which refers to each decision by its number.

The same records are kept in both repositories (`docs/adr/`); a change to a decision is made in both. A changed decision gets a new ADR that supersedes the old one (ADR-001).

## Overview

| ADR | Title | Status |
| --- | --- | --- |
| [ADR-001](0001-record-architecture-decisions.md) | Record architecture decisions | Accepted |
| [ADR-002](0002-angular-single-page-application.md) | Angular single-page application as the front-end | Accepted |
| [ADR-003](0003-java-and-spring-boot.md) | Java and Spring Boot for the back-end services | Accepted |
| [ADR-004](0004-three-services-by-business-capability.md) | Three services split by business capability | Accepted; refined by ADR-010 (Account Service) and ADR-014 (no Appointment Service) |
| [ADR-005](0005-one-postgresql-database-per-service.md) | One PostgreSQL database per service | Accepted |
| [ADR-006](0006-login-with-google-sign-in.md) | Login with Google Sign-In | Accepted (14 October 2026, after the increment 1 spike); extended by ADR-010 |
| [ADR-007](0007-synchronous-rest-between-services.md) | Synchronous REST between services; no message broker yet | Accepted |
| [ADR-008](0008-early-deployment-to-managed-container-platform.md) | Early deployment of Docker containers to a managed container platform | Accepted |
| [ADR-009](0009-two-repositories.md) | Two repositories: one for the front-end, one for the back-end services | Accepted |
| [ADR-010](0010-email-and-password-sign-in.md) | Email and password sign-in next to Google, in a separate Account Service | Accepted (28 October 2026); completed by ADR-011 |
| [ADR-011](0011-email-through-smtp-and-email-verification.md) | Email through SMTP with Brevo, and email verification | Accepted (11 November 2026) |
| [ADR-012](0012-encrypt-personal-data-per-service.md) | Encrypt personal data in every service, with its own key | Accepted (4 November 2026) |
| [ADR-013](0013-gateway-secret-instead-of-a-private-network.md) | A gateway secret instead of a private network | Accepted (17 November 2026) |
| [ADR-014](0014-appointments-in-the-messaging-service.md) | Appointments in the Messaging Service | Accepted (23 November 2026); supersedes the Appointment Service of ADR-004 |
| [ADR-015](0015-scheduled-work-on-apps-that-sleep.md) | Scheduled work on apps that sleep | Accepted (1 December 2026) |
| [ADR-016](0016-observability-through-structured-logs.md) | Observability through structured logs in Log Analytics | Accepted (2 December 2026) |
| [ADR-017](0017-releasing-without-users-noticing.md) | Releasing without users noticing | Accepted (2 December 2026) |

## Template

Every ADR has the same parts: **Status**, **Context**, **Options considered** (with pros and cons), **Decision** and **Consequences**.
