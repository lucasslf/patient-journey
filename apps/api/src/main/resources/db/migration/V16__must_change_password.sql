-- M24: operator-seeded doctor accounts must replace the initial password.
-- Existing self-registered patients and already-onboarded doctors keep
-- working (default false); onboarding/assisted-reset SQL sets true.
ALTER TABLE users
    ADD COLUMN must_change_password BOOLEAN NOT NULL DEFAULT FALSE;
