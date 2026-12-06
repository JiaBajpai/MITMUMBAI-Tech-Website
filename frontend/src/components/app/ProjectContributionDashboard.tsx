import { useCallback, useState } from 'react'
import { projectsApi } from '../../api/projects'
import { AppButton, EmptyState, ErrorState, LoadingState, StatusBadge } from './AppUI'
import { useRemoteData } from '../../hooks/useRemoteData'

export default function ProjectContributionDashboard({ projectId, canRefresh }: { projectId: number; canRefresh: boolean }) {
  const [days, setDays] = useState(30)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const load = useCallback((signal: AbortSignal) => projectsApi.analytics(projectId, days, signal), [projectId, days])
  const analytics = useRemoteData(`project-github-analytics-${projectId}-${days}`, load)

  async function refresh() {
    setBusy(true); setError(null)
    try { await projectsApi.refreshAnalytics(projectId, days); analytics.reload() }
    catch (cause) { setError(cause instanceof Error ? cause.message : 'Contribution analytics could not be refreshed.') }
    finally { setBusy(false) }
  }

  const data = analytics.data
  return <section className="app-content-section">
    <div className="app-section-title-row">
      <h2 className="app-section-heading">Contribution dashboard</h2>
      <div className="app-project-actions">
        <label className="app-field inline-field"><span>Window</span><select value={days} onChange={(event) => setDays(Number(event.target.value))}><option value={7}>Last 7 days</option><option value={30}>Last 30 days</option><option value={90}>Last 90 days</option><option value={365}>Last year</option></select></label>
        {canRefresh && <AppButton variant="secondary" disabled={busy} onClick={() => void refresh()}>{busy ? 'Refreshing…' : 'Refresh data'}</AppButton>}
      </div>
    </div>
    <p className="app-muted">Counts cover activity in currently linked repositories for the selected window. Unlinked repository history is preserved but excluded from current project totals.</p>
    {error && <p className="app-notice error" role="alert">{error}</p>}
    {analytics.loading && <LoadingState label="Loading contribution analytics" />}
    {analytics.error && <ErrorState error={analytics.error} onRetry={analytics.reload} />}
    {data && <>
      <div className="app-metric-grid">
        <Metric label="Commits" value={data.totals.commits} />
        <Metric label="PRs opened" value={data.totals.pullRequestsOpened} />
        <Metric label="PRs merged" value={data.totals.pullRequestsMerged} />
        <Metric label="Issues opened" value={data.totals.issuesOpened} />
        <Metric label="Issues closed" value={data.totals.issuesClosed} />
        <Metric label="Active contributors" value={data.totals.activeContributors} />
        <Metric label="Identity mapped" value={data.totals.mappedContributors} />
        <Metric label="Unmapped" value={data.totals.unmappedContributors} />
      </div>
      <section className="app-detail-section"><h3>Contribution by member</h3>{data.contributors.length ? <div className="app-table-wrap"><table className="app-table"><thead><tr><th>Member</th><th>GitHub</th><th>Commits</th><th>PRs opened</th><th>PRs merged</th><th>Issues opened</th><th>Issues closed</th></tr></thead><tbody>{data.contributors.map((contributor) => <tr key={contributor.kernelUserId}><td>User {contributor.kernelUserId}</td><td>{contributor.githubLogin || '—'}</td><td>{contributor.commits}</td><td>{contributor.pullRequestsOpened}</td><td>{contributor.pullRequestsMerged}</td><td>{contributor.issuesOpened}</td><td>{contributor.issuesClosed}</td></tr>)}</tbody></table></div> : <EmptyState title="No mapped contributions in this window">Only activity linked to a connected Kernel GitHub identity is attributed to members.</EmptyState>}</section>
      <section className="app-detail-section"><h3>Contribution by repository</h3>{data.repositories.length ? <div className="app-table-wrap"><table className="app-table"><thead><tr><th>Repository</th><th>Commits</th><th>PRs opened</th><th>PRs merged</th><th>Issues opened</th><th>Issues closed</th></tr></thead><tbody>{data.repositories.map((repository) => <tr key={repository.repositoryId}><td>{repository.fullName}</td><td>{repository.commits}</td><td>{repository.pullRequestsOpened}</td><td>{repository.pullRequestsMerged}</td><td>{repository.issuesOpened}</td><td>{repository.issuesClosed}</td></tr>)}</tbody></table></div> : <EmptyState title="No linked repositories">Link a GitHub repository to collect contribution data.</EmptyState>}</section>
      <section className="app-detail-section"><h3>Recent activity</h3>{data.recentActivity.length ? <div className="app-table-wrap"><table className="app-table"><thead><tr><th>Activity</th><th>Title</th><th>Repository</th><th>Actor</th><th>Kernel account</th><th>When</th></tr></thead><tbody>{data.recentActivity.map((item, index) => <tr key={`${item.type}-${item.externalId}-${index}`}><td><StatusBadge value={item.type} /></td><td><a className="app-inline-link" href={item.url} target="_blank" rel="noreferrer">{item.title}</a></td><td>{item.repositoryFullName}</td><td>{item.actorLogin || 'Unknown'}</td><td>{item.kernelUserId ?? 'Unlinked'}</td><td>{new Date(item.occurredAt).toLocaleString()}</td></tr>)}</tbody></table></div> : <p>No activity was recorded in this window.</p>}</section>
    </>}
  </section>
}

function Metric({ label, value }: { label: string; value: number }) {
  return <div className="app-metric"><span>{label}</span><strong>{value}</strong></div>
}
