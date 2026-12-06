-- V24: Super Admin account deletion through soft deletion and anonymization.
--
-- Accounts are never hard-deleted by the application. Historical rows in
-- projects, tasks, attendance, GitHub contributions and audit logs reference
-- users through RESTRICT foreign keys, so removing the users row would either
-- destroy institutional history or fail outright.
--
-- A deleted account keeps its system id (so historical references remain
-- valid) but becomes inactive, is permanently barred from signing in, and has
-- its personal identity fields anonymized by the application.
--
-- This migration is additive and does not alter existing foreign keys.

ALTER TABLE users
    ADD COLUMN deleted_at TIMESTAMPTZ,
    ADD COLUMN deleted_by BIGINT,
    ADD CONSTRAINT fk_users_deleted_by FOREIGN KEY (deleted_by)
        REFERENCES users (id) ON DELETE SET NULL,
    ADD CONSTRAINT ck_users_deleted_inactive CHECK (deleted_at IS NULL OR active = FALSE);

CREATE INDEX ix_users_deleted_at
    ON users (deleted_at DESC)
    WHERE deleted_at IS NOT NULL;

COMMENT ON COLUMN users.deleted_at IS
    'When the account was deleted by a Super Admin. NULL for live accounts.';
COMMENT ON COLUMN users.deleted_by IS
    'Super Admin who deleted the account. NULL for rows that predate V24 or after actor deletion.';
COMMENT ON COLUMN users.email IS
    'Kernel ID / registered email. Deleted accounts are anonymized to deleted+<id>@deleted.kernel.invalid.';
