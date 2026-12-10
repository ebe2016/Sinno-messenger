<!--
  File: docs/course-enrollment.md
  Purpose: The approved plan for course enrollment and payment from WhatsApp and Instagram.
  What it does: Lists the requirements and the step-by-step build and acceptance checks.
  Created: 2026-12-10
-->
# Course enrollment and payment handoff

Approved 10 December 2026. Baseline A067.

## Requirements

- Students can start registration from WhatsApp or Instagram, browse published courses, pick a session, see the current fee and timetable, and open the exact course page on svt.ac.tz.
- WhatsApp uses an approved Flow when enabled. Instagram uses DM choices and a course-specific SVT registration link. The site is also the fallback for WhatsApp.
- SVT validates its required student fields, verifies identities before resuming across channels, and stores a single enrollment per student and session. Review the selection and total before starting payment.
- Use “Start payment in chat.” The “Start payment” action opens secure Snippe checkout for that SVT enrollment. Full native chat checkout is a future enhancement subject to eligibility verification.
- Treat checkout return as pending until SVT verifies the transaction reference, amount and currency against Snippe. Repeated callbacks must not duplicate enrollments, confirmations or access grants. Handle pending, failed, expired and retried payments against the same enrollment.
- Send confirmation and authorized access only after verification. Show “Join Zoom” when SVT publishes the link for the verified student's session.
- A successful publication in SVT triggers catalog refresh. Read current fees and availability from SVT at registration and payment. Use AI to explain verified data and answer questions.

## Implementation and acceptance

| Step | Work | Verification |
| --- | --- | --- |
| 1 | Wire the existing SINNOGRAM response prompt to describe checkout accurately. | Check English and Swahili replies and the officer handoff on payment disputes. |
| 2 | Trace the live SVT registration, course/session identifiers, Snippe checkout and Zoom access. Reuse those services for chat entry. | Both channels produce the same record and display the same fee as the course page. |
| 3 | Add verified Meta messaging adapters, course choices, WhatsApp Flow and Instagram registration links. | Run test-account journeys from each channel and verify identity before resuming across channels. |
| 4 | Integrate Snippe payment initiation and verified SVT status. | Test pending return, amount mismatch, failed or expired checkout, retries and duplicate callbacks. |
| 5 | Add publish-driven catalog refresh and authorized enrollment and Zoom notifications. | Publishing updates the catalog. Unpaid users receive no gated link. Eligible users receive the correct published session link. |

The Android notification-reply path can send text guidance. Registration Flows, Instagram messaging, payment confirmation and Zoom delivery require the live integrations and account testing.
