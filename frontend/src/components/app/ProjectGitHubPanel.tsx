import { Fragment, useCallback, useState, type ReactNode } from 'react'
import { projectsApi } from '../../api/projects'
import type { GitHubContributionVerification, GitHubRepository } from '../../api/types'
import { AppButton, EmptyState, ErrorState, LoadingState, StatusBadge } from './AppUI'
import { useRemoteData } from '../../hooks/useRemoteData'

interface ProjectGitHubPanelProps {
  projectId: number
  canManage: boolean
  canVerify: boolean
}

export default function ProjectGitHubPanel({ projectId, canManage, canVerify }: ProjectGitHubPanelProps) {
  const [selectedRepo, setSelectedRepo] = useState('')
  const [notice, setNotice] = useState<string | null>(null)
  const [actionError, setActionError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  const [expanded, setExpanded] = useState<number | null>(null)
  const [historyLoading, setHistoryLoading] = useState<number | null>(null)
  const [history, setHistory] = useState<Record<number, GitHubContributionVerification[]>>({})

  const loadRepositories = useCallback((signal: AbortSignal) => projectsApi.linkedRepositories(projectId, signal), [projectId])
  const loadAccessible = useCallback((signal: AbortSignal) => canManage
    ? projectsApi.accessibleRepositories(signal)
    : Promise.resolve([] as GitHubRepository[]), [canManage])
  const loadActivity = useCallback((signal: AbortSignal) => projectsApi.activity(projectId, signal), [projectId])

  const repositories = useRemoteData(`project-github-repositories-${projectId}`, loadRepositories)
  const accessible = useRemoteData(`project-github-accessible-${projectId}-${canManage}`, loadAccessible)
  const activity = useRemoteData(`project-github-activity-${projectId}`, loadActivity)

  async function run(work: () => Promise<unknown>, message: string) {
    setBusy(true); setNotice(null); setActionError(null)
    try {
      await work()
      setNotice(message)
      setSelectedRepo('')
      repositories.reload(); accessible.reload(); activity.reload()
    } catch (cause) {
      setActionError(cause instanceof Error ? cause.message : 'The GitHub action could not be completed.')
    } finally {
      setBusy(false)
    }
  }

  async function link() {
    if (!selectedRepo) return
    await run(() => projectsApi.linkRepository(projectId, Number(selectedRepo)), 'GitHub repository linked.')
  }

  async function unlink(linkId: number, fullName: string) {
    if (!window.confirm(`Unlink ${fullName}? Historical contributions are kept.`)) return
    await run(() => projectsApi.unlinkRepositoryById(projectId, linkId), 'GitHub repository unlinked. History was preserved.')
  }

  async function verify(contributionId: number) {
    await run(() => projectsApi.verifyContribution(projectId, contributionId), 'Contribution verified.')
  }

  async function reject(contributionId: number) {
    const reason = window.prompt('Why are you rejecting this contribution? A reason is required.')
    if (reason === null) return
    if (!reason.trim()) {
      setNotice(null)
      setActionError('A rejection reason is required.')
      return
    }
    await run(() => projectsApi.rejectContribution(projectId, contributionId, reason.trim()), 'Contribution rejected.')
  }

  async function toggleHistory(contributionId: number) {
    if (expanded === contributionId) { setExpanded(null); return }
    setActionError(null)
    setExpanded(contributionId)
    setHistoryLoading(contributionId)
    try {
      const entries = await projectsApi.contributionHistory(projectId, contributionId)
      setHistory((current) => ({ ...current, [contributionId]: entries }))
    } catch (cause) {
      setActionError(cause instanceof Error ? cause.message : 'Verification history could not be loaded.')
      setExpanded(null)
    } finally {
      setHistoryLoading(null)
    }
  }

  const data = activity.data
  const linked = repositories.data ?? []

  return <section className="app-content-section">
    <div className="app-section-title-row">
      <h2 className="app-section-heading">GitHub repositories</h2>
      <AppButton variant="secondary" disabled={busy || activity.loading} onClick={() => void run(() => projectsApi.refreshActivity(projectId), 'GitHub activity refreshed.')}>{busy ? 'Working…' : 'Refresh activity'}</AppButton>
    </div>
    {notice && <p className="app-notice success" role="status">{notice}</p>}
    {actionError && <p className="app-notice error" role="alert">{actionError}</p>}
    {repositories.loading && <LoadingState label="Loading linked repositories" />}
    {repositories.error && <ErrorState error={repositories.error} onRetry={repositories.reload} />}
    {!repositories.loading && !repositories.error && linked.length === 0 && <EmptyState title="No GitHub repositories linked">An authorized project manager can link one or more repositories. Contributions and pull requests appear here after linking.</EmptyState>}
    {linked.length > 0 && <div className="app-table-wrap"><table className="app-table"><thead><tr><th>Repository</th><th>Visibility</th><th>Branch</th><th>Language</th><th>Sync</th><th /></tr></thead><tbody>{linked.map((repository) => <tr key={repository.id}><td><a className="app-inline-link" href={repository.htmlUrl} target="_blank" rel="noreferrer">{repository.fullName} ↗</a></td><td>{repository.visibility}</td><td>{repository.defaultBranch || '—'}</td><td>{repository.language || '—'}</td><td><StatusBadge value={repository.syncStatus || 'NEVER'} />{repository.lastSyncedAt && <small className="app-muted"> · {new Date(repository.lastSyncedAt).toLocaleString()}</small>}</td><td>{canManage && <button className="app-button app-danger-button" disabled={busy} onClick={() => void unlink(repository.id as number, repository.fullName)}>Unlink</button>}</td></tr>)}</tbody></table></div>}

    {canManage && <div className="repo-linker">
      {accessible.loading && <LoadingState label="Loading accessible repositories" />}
      {accessible.error && <ErrorState error={accessible.error} onRetry={accessible.reload} />}
      {accessible.data && (accessible.data.length
        ? <><label className="app-field"><span>Link another repository</span><select value={selectedRepo} onChange={(event) => setSelectedRepo(event.target.value)}><option value="">Select repository</option>{accessible.data.map((repository) => <option key={repository.githubRepoId} value={repository.githubRepoId}>{repository.fullName} · {repository.visibility}{repository.projectId ? ' · already linked' : ''}</option>)}</select></label><AppButton disabled={!selectedRepo || busy} onClick={() => void link()}>Link repository</AppButton></>
        : <EmptyState title="No accessible repositories">Connect GitHub with repository access before linking a project repository.</EmptyState>)}
    </div>}

    <div className="app-section-title-row"><h3>Project activity</h3>{data && <span className="app-muted">Updated {new Date(data.generatedAt).toLocaleString()}</span>}</div>
    {activity.loading && <LoadingState label="Loading GitHub activity" />}
    {activity.error && <ErrorState error={activity.error} onRetry={activity.reload} />}
    {data?.warnings.map((warning) => <p className="app-notice error" key={warning} role="status">{warning}</p>)}
    {data && linked.length > 0 && <>
      <ActivityTable
        title="Recent commits"
        empty="No commits have been synchronized for the linked repositories."
        headers={['Commit', 'Author', 'Repository', 'Date', 'Kernel account', 'Verification', '']}
        rows={data.recentCommits.map((commit) => (
          <Fragment key={commit.id}>
            <tr>
              <td><a className="app-inline-link" href={commit.url} target="_blank" rel="noreferrer">{commit.message || commit.sha.slice(0, 8)}</a></td>
              <td>{commit.authorLogin}</td>
              <td>{commit.repositoryFullName || '—'}</td>
              <td>{new Date(commit.committedAt).toLocaleDateString()}</td>
              <td>{commit.kernelUserId ?? 'Unlinked'}</td>
              <td>
                <StatusBadge value={commit.status} />
                {commit.status === 'VERIFIED' && commit.verifierName && <small className="app-muted"> · {commit.verifierName}{commit.verifiedAt ? ` · ${new Date(commit.verifiedAt).toLocaleString()}` : ''}</small>}
                {commit.status === 'REJECTED' && <small className="app-muted"> · {commit.verifierName || `User ${commit.verifierId}`}{commit.rejectedAt ? ` · ${new Date(commit.rejectedAt).toLocaleString()}` : ''}</small>}
                {commit.status === 'REJECTED' && commit.rejectionReason && <div className="app-field-error">Reason: {commit.rejectionReason}</div>}
              </td>
              <td>
                <span className="app-table-actions">
                  {canVerify && commit.status === 'PENDING' && <>
                    <button className="app-button secondary" disabled={busy} onClick={() => void verify(commit.id)}>Verify</button>
                    <button className="app-button app-danger-button" disabled={busy} onClick={() => void reject(commit.id)}>Reject</button>
                  </>}
                  {commit.status !== 'PENDING' && <button className="app-button secondary" disabled={historyLoading === commit.id} onClick={() => void toggleHistory(commit.id)}>{expanded === commit.id ? 'Hide history' : 'History'}</button>}
                </span>
              </td>
            </tr>
            {expanded === commit.id && <tr><td colSpan={7}>
              {historyLoading === commit.id && <LoadingState label="Loading history" />}
              {historyLoading !== commit.id && (history[commit.id]?.length
                ? <ul className="app-decision-history">{history[commit.id].map((entry) => <li key={entry.id}><StatusBadge value={entry.decision} /> <span className="app-muted">{entry.verifierName || `User ${entry.verifierId}`} · {new Date(entry.decidedAt).toLocaleString()}</span>{entry.reason && <div>{entry.reason}</div>}</li>)}</ul>
                : <p className="app-muted">No verification decisions recorded for this contribution.</p>)}
            </td></tr>}
          </Fragment>
        ))}
      />
      <ActivityTable
        title="Pull requests"
        empty="No pull requests have been synchronized for the linked repositories."
        headers={['PR', 'Title', 'Author', 'Repository', 'Opened', 'Status', 'Merged']}
        rows={data.pullRequests.map((pr) => <tr key={pr.id}><td>#{pr.number}</td><td><a className="app-inline-link" href={pr.htmlUrl} target="_blank" rel="noreferrer">{pr.title}</a></td><td>{pr.authorLogin || 'Unknown'}</td><td>{pr.repositoryFullName}</td><td>{new Date(pr.createdAt).toLocaleDateString()}</td><td><StatusBadge value={pr.state} /></td><td>{pr.mergedAt ? new Date(pr.mergedAt).toLocaleDateString() : '—'}</td></tr>)}
      />
      <ActivityTable
        title="Issues"
        empty="No issues have been synchronized for the linked repositories."
        headers={['Issue', 'Title', 'Author', 'Repository', 'Opened', 'Status', 'Closed']}
        rows={data.issues.map((issue) => <tr key={issue.id}><td>#{issue.number}</td><td><a className="app-inline-link" href={issue.htmlUrl} target="_blank" rel="noreferrer">{issue.title}</a></td><td>{issue.authorLogin || 'Unknown'}</td><td>{issue.repositoryFullName}</td><td>{new Date(issue.createdAt).toLocaleDateString()}</td><td><StatusBadge value={issue.state} /></td><td>{issue.closedAt ? new Date(issue.closedAt).toLocaleDateString() : '—'}</td></tr>)}
      />
      <div className="app-grid-2">
        <section className="app-detail-section"><h3>Contributors</h3>{data.contributors.length ? <div className="app-table-wrap"><table className="app-table"><thead><tr><th>GitHub user</th><th>Commits</th><th>Kernel account</th></tr></thead><tbody>{data.contributors.map((contributor) => <tr key={contributor.githubUserId}><td><a className="app-inline-link" href={`https://github.com/${contributor.login}`} target="_blank" rel="noreferrer">{contributor.login}</a></td><td>{contributor.contributions}</td><td>{contributor.kernelUserId ?? 'Unlinked'}</td></tr>)}</tbody></table></div> : <p>No contributor data is available.</p>}</section>
        <section className="app-detail-section"><h3>Languages</h3>{data.languages.length ? <div className="app-project-tags">{data.languages.map((language) => <span className="app-tag" key={language.language}>{language.language} · {formatBytes(language.bytes)}</span>)}</div> : <p>No language data is available.</p>}</section>
      </div>
    </>}
  </section>
}

function ActivityTable({ title, empty, headers, rows }: { title: string; empty: string; headers: string[]; rows: ReactNode[] }) {
  return <section className="app-detail-section"><h3>{title}</h3>{rows.length ? <div className="app-table-wrap"><table className="app-table"><thead><tr>{headers.map((header) => <th key={header}>{header}</th>)}</tr></thead><tbody>{rows}</tbody></table></div> : <p>{empty}</p>}</section>
}

function formatBytes(bytes: number) {
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`
}
