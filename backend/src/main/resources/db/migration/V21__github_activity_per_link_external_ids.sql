-- V21: scope externally-identified pull requests and issues to their repository link.
-- A GitHub repository can be unlinked and later re-linked (possibly to another project).
-- Keeping external IDs unique per link preserves the historical rows of the previous link
-- while allowing the new active link to store fresh synchronized activity.

ALTER TABLE github_pull_requests
    DROP CONSTRAINT uq_github_pull_requests_external;

ALTER TABLE github_pull_requests
    ADD CONSTRAINT uq_github_pull_requests_link_external
        UNIQUE (project_github_repository_id, github_pr_id);

ALTER TABLE github_issues
    DROP CONSTRAINT uq_github_issues_external;

ALTER TABLE github_issues
    ADD CONSTRAINT uq_github_issues_link_external
        UNIQUE (project_github_repository_id, github_issue_id);
