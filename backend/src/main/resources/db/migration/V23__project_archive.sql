-- V23: safe project removal through archival.
--
-- Projects are never hard-deleted by the application. Archiving reuses the
-- existing ARCHIVED status and adds the minimum metadata required to explain
-- who archived the project, when, and which status to restore it to.
--
-- This migration is additive and backfills existing archived rows only.

ALTER TABLE projects
    ADD COLUMN archived_at TIMESTAMPTZ,
    ADD COLUMN archived_by BIGINT,
    ADD COLUMN archived_from_status VARCHAR(30),
    ADD CONSTRAINT fk_projects_archived_by FOREIGN KEY (archived_by)
        REFERENCES users (id) ON DELETE SET NULL,
    ADD CONSTRAINT ck_projects_archived_from_status CHECK (
        archived_from_status IS NULL OR archived_from_status IN (
            'PROPOSED', 'UNDER_REVIEW', 'CHANGES_REQUESTED', 'APPROVED',
            'ACTIVE', 'PAUSED', 'COMPLETED', 'REJECTED'
        )
    );

-- Existing ARCHIVED projects predate this metadata. Preserve their historical
-- archiving point using the last update timestamp; the actor stays unknown.
UPDATE projects
SET archived_at = updated_at
WHERE status = 'ARCHIVED' AND archived_at IS NULL;

CREATE INDEX ix_projects_archived_at
    ON projects (archived_at DESC)
    WHERE archived_at IS NOT NULL;

COMMENT ON COLUMN projects.archived_at IS
    'When the project was archived. NULL for active projects.';
COMMENT ON COLUMN projects.archived_by IS
    'Administrator who archived the project. NULL for projects archived before V23 or after actor deletion.';
COMMENT ON COLUMN projects.archived_from_status IS
    'Status the project had immediately before archiving; used by an authorized restore.';
