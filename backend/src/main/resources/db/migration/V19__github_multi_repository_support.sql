-- V19: project GitHub repository linking, multi-repository support and soft unlink.
-- Historical rows (and their contributions) are preserved; only active rows are unique.

ALTER TABLE project_github_repositories
    DROP CONSTRAINT uq_project_github_repositories_project,
    DROP CONSTRAINT uq_project_github_repositories_github_repo,
    ADD COLUMN default_branch VARCHAR(255),
    ADD COLUMN language       VARCHAR(100),
    ADD COLUMN unlinked_at    TIMESTAMPTZ,
    ADD COLUMN unlinked_by    BIGINT,
    ADD COLUMN last_synced_at TIMESTAMPTZ,
    ADD COLUMN sync_status    VARCHAR(20) NOT NULL DEFAULT 'NEVER',
    ADD COLUMN sync_error     VARCHAR(1000),
    ADD CONSTRAINT fk_project_github_repositories_unlinked_by FOREIGN KEY (unlinked_by)
        REFERENCES users (id) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_project_github_repositories_unlink_state CHECK (
        (unlinked_at IS NULL AND unlinked_by IS NULL)
        OR (unlinked_at IS NOT NULL AND unlinked_by IS NOT NULL)
    ),
    ADD CONSTRAINT ck_project_github_repositories_sync_status CHECK (
        sync_status IN ('NEVER', 'SYNCING', 'SUCCESS', 'PARTIAL', 'ERROR', 'UNLINKED')
    );

-- A GitHub repository may be active on at most one Kernel project. Re-linking after
-- an unlink is allowed because only active rows are constrained.
CREATE UNIQUE INDEX uq_project_github_repositories_active_repo
    ON project_github_repositories (github_repo_id)
    WHERE unlinked_at IS NULL;

CREATE INDEX ix_project_github_repositories_active_project
    ON project_github_repositories (project_id)
    WHERE unlinked_at IS NULL;

CREATE INDEX ix_project_github_repositories_unlinked
    ON project_github_repositories (unlinked_at) WHERE unlinked_at IS NOT NULL;
