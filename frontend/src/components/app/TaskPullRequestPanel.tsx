import { useCallback, useState, type FormEvent } from 'react'
import { projectsApi } from '../../api/projects'
import { tasksApi } from '../../api/tasks'
import type { GitHubRepository, Task } from '../../api/types'
import { AppButton, EmptyState, ErrorState, LoadingState, StatusBadge } from './AppUI'
import { useRemoteData } from '../../hooks/useRemoteData'

interface TaskPullRequestPanelProps {
  task: Task
  canContribute: boolean
}

/**
 * Pull requests are supporting evidence only: merging a PR never marks the task
 * complete or verified. Those transitions keep their existing dedicated actions.
 */
export default function TaskPullRequestPanel({ task, canContribute }: TaskPullRequestPanelProps) {
  const projectId = task.projectId
  const [repoId, setRepoId] = useState('')
  const [number, setNumber] = useState('')
  const [busy, setBusy] = useState(false)
  const [notice, setNotice] = useState<string | null>(null)
  const [actionError, setActionError] = useState<string | null>(null)

  const loadPullRequests = useCallback((signal: AbortSignal) => tasksApi.pullRequests(task.id, signal), [task.id])
  const loadRepositories = useCallback((signal: AbortSignal) => projectId
    ? projectsApi.linkedRepositories(projectId, signal)
    : Promise.resolve([] as GitHubRepository[]), [projectId])

  const pullRequests = useRemoteData(`task-pull-requests-${task.id}`, loadPullRequests)
  const repositories = useRemoteData(`task-project-repositories-${projectId ?? 'none'}`, loadRepositories)

  async function run(work: () => Promise<unknown>, message: string) {
    setBusy(true); setNotice(null); setActionError(null)
    try {
      await work()
      setNotice(message)
      setNumber('')
      pullRequests.reload()
    } catch (cause) {
      setActionError(cause instanceof Error ? cause.message : 'The pull request action could not be completed.')
    } finally {
      setBusy(false)
    }
  }

  async function attach(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!repoId || !number) {
      setActionError('Select a linked repository and enter a pull request number.')
      return
    }
    await run(() => tasksApi.attachPullRequest(task.id, Number(repoId), Number(number)), 'Pull request attached to this task.')
  }

  async function detach(associationId: number, label: string) {
    if (!window.confirm(`Detach ${label} from this task? Task status is not affected.`)) return
    await run(() => tasksApi.detachPullRequest(task.id, associationId), 'Pull request detached.')
  }

  const linked = repositories.data ?? []
  const items = pullRequests.data ?? []

  return <section className="app-detail-section app-content-section">
    <div className="app-section-title-row">
      <h2 className="app-section-heading">Pull requests</h2>
      <AppButton variant="secondary" disabled={busy || pullRequests.loading} onClick={() => void run(() => tasksApi.syncPullRequests(task.id), 'Pull request status refreshed.')}>
        {busy ? 'Working…' : 'Refresh status'}
      </AppButton>
    </div>
    <p className="app-muted">Attach pull requests from a repository linked to this task's project. Merge status is informational and does not complete or verify the task.</p>
    {notice && <p className="app-notice success" role="status">{notice}</p>}
    {actionError && <p className="app-notice error" role="alert">{actionError}</p>}
    {!projectId && <EmptyState title="No project linked">This task is not associated with a Kernel project, so there are no linked repositories to attach pull requests from.</EmptyState>}
    {projectId && pullRequests.loading && <LoadingState label="Loading pull requests" />}
    {projectId && pullRequests.error && <ErrorState error={pullRequests.error} onRetry={pullRequests.reload} />}
    {projectId && !pullRequests.loading && !pullRequests.error && items.length === 0 && <EmptyState title="No pull requests attached">Attach a pull request to keep its status visible alongside this task.</EmptyState>}
    {items.length > 0 && <div className="app-table-wrap"><table className="app-table">
      <thead><tr><th>PR</th><th>Title</th><th>Repository</th><th>Author</th><th>Status</th><th>Opened</th><th>Merged</th><th /></tr></thead>
      <tbody>{items.map((pullRequest) => <tr key={pullRequest.associationId}>
        <td>#{pullRequest.number}</td>
        <td><a className="app-inline-link" href={pullRequest.htmlUrl} target="_blank" rel="noreferrer">{pullRequest.title}</a></td>
        <td>{pullRequest.repositoryFullName}</td>
        <td>{pullRequest.authorLogin || 'Unknown'}</td>
        <td><StatusBadge value={pullRequest.merged ? 'MERGED' : pullRequest.state} />{pullRequest.draft && <small className="app-muted"> · draft</small>}</td>
        <td>{new Date(pullRequest.createdAt).toLocaleDateString()}</td>
        <td>{pullRequest.mergedAt ? new Date(pullRequest.mergedAt).toLocaleDateString() : '—'}</td>
        <td>{canContribute && <button className="app-button app-danger-button" disabled={busy} onClick={() => void detach(pullRequest.associationId, `#${pullRequest.number}`)}>Detach</button>}</td>
      </tr>)}</tbody>
    </table></div>}

    {canContribute && projectId && <form className="app-form evidence-form" onSubmit={(event) => void attach(event)}>
      <h3>Attach a pull request</h3>
      {repositories.loading && <LoadingState label="Loading linked repositories" />}
      {repositories.error && <ErrorState error={repositories.error} onRetry={repositories.reload} />}
      {repositories.data && (linked.length
        ? <>
          <label className="app-field"><span>Repository</span><select value={repoId} onChange={(event) => setRepoId(event.target.value)}><option value="">Select repository</option>{linked.map((repository) => <option key={repository.githubRepoId} value={repository.githubRepoId}>{repository.fullName}</option>)}</select></label>
          <label className="app-field"><span>Pull request number</span><input type="number" min="1" value={number} onChange={(event) => setNumber(event.target.value)} placeholder="42" /></label>
          <div className="app-form-actions"><AppButton type="submit" disabled={busy || !repoId || !number}>{busy ? 'Attaching…' : 'Attach pull request'}</AppButton></div>
        </>
        : <EmptyState title="No linked repositories">A project manager must link a GitHub repository before pull requests can be attached.</EmptyState>)}
    </form>}
  </section>
}
