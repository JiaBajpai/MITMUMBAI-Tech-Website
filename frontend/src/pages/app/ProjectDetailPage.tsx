import { useCallback, useMemo, useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { domainsApi } from '../../api/domains'
import { projectsApi } from '../../api/projects'
import { useAuth } from '../../app/useAuth'
import ProjectContributionDashboard from '../../components/app/ProjectContributionDashboard'
import ProjectForm from '../../components/app/ProjectForm'
import ProjectGitHubPanel from '../../components/app/ProjectGitHubPanel'
import ProjectTeamForm from '../../components/app/ProjectTeamForm'
import { AppButton, EmptyState, ErrorState, LoadingState, PageHeader, StatusBadge } from '../../components/app/AppUI'
import { useRemoteData } from '../../hooks/useRemoteData'

export default function ProjectDetailPage() {
  const { id: idParam } = useParams()
  const id = Number(idParam)
  const { user } = useAuth()
  const navigate = useNavigate()
  const [editing, setEditing] = useState(false)
  const [editingTeam, setEditingTeam] = useState(false)
  const [saving, setSaving] = useState(false)
  const [teamSaving, setTeamSaving] = useState(false)
  const [notice, setNotice] = useState<{ tone: 'success' | 'error'; text: string } | null>(null)
  const [reviewComment, setReviewComment] = useState('')
  const [removeOpen, setRemoveOpen] = useState(false)
  const [removeConfirmName, setRemoveConfirmName] = useState('')
  const [removeBusy, setRemoveBusy] = useState(false)
  const [removeError, setRemoveError] = useState<string | null>(null)
  const [restoreBusy, setRestoreBusy] = useState(false)
  const loadProject = useCallback((signal: AbortSignal) => projectsApi.get(id, signal), [id])
  const loadMembers = useCallback((signal: AbortSignal) => projectsApi.members(id, signal), [id])
  const loadDomains = useCallback((signal: AbortSignal) => domainsApi.list(signal), [])
  const project = useRemoteData(`project-${id}`, loadProject)
  const members = useRemoteData(`project-members-${id}`, loadMembers)
  const domains = useRemoteData('domains-for-project-detail', loadDomains)
  const projectData = project.data
  const membership = useMemo(() => projectData?.members.find((item) => item.userId === user?.id), [projectData, user?.id])
  const permissions = projectData?.permissions
  const canManage = Boolean(permissions?.canManage)
  const canReview = Boolean(permissions?.canReview)
  const canVerify = Boolean(permissions?.canVerifyContributions)
  const canManageTeam = Boolean(permissions?.canManageTeam)
  const canContribute = Boolean(permissions?.canContribute) || membership?.status === 'ACTIVE'
  const canArchive = Boolean(permissions?.canArchive)
  const archived = projectData?.status === 'ARCHIVED'
  const activeMembers = projectData?.members.filter((member) => member.status === 'ACTIVE').length || 0
  const domainName = domains.data?.find((domain) => domain.id === projectData?.domainId)?.name || 'Unassigned domain'

  const teamNameFor = useMemo(() => {
    const names = new Map<number, string>()
    if (projectData?.teamLeader?.userId) names.set(projectData.teamLeader.userId, projectData.teamLeader.fullName)
    projectData?.teamMembers.forEach((member) => { if (member.userId) names.set(member.userId, member.fullName) })
    return names
  }, [projectData])

  async function action(work: () => Promise<unknown>, message: string) {
    setNotice(null)
    try { await work(); setNotice({ tone: 'success', text: message }); project.reload(); members.reload() }
    catch (error) { setNotice({ tone: 'error', text: error instanceof Error ? error.message : 'The action could not be completed.' }) }
  }
  async function saveProject(request: Parameters<typeof projectsApi.update>[1]) {
    setSaving(true)
    try { await projectsApi.update(id, request); setEditing(false); setNotice({ tone: 'success', text: 'Project updated.' }); project.reload() }
    finally { setSaving(false) }
  }
  async function saveTeam(request: Parameters<typeof projectsApi.updateTeam>[1]) {
    setTeamSaving(true)
    try { await projectsApi.updateTeam(id, request); setEditingTeam(false); setNotice({ tone: 'success', text: 'Project team updated.' }); project.reload() }
    finally { setTeamSaving(false) }
  }
  async function removeProject() {
    if (!projectData || removeConfirmName.trim() !== projectData.name) return
    setRemoveBusy(true)
    setRemoveError(null)
    try {
      await projectsApi.remove(id)
      navigate('/app/projects', { state: { notice: `“${projectData.name}” was archived. It is now read-only and hidden from active listings.` } })
    } catch (error) {
      setRemoveError(error instanceof Error ? error.message : 'The project could not be archived.')
    } finally {
      setRemoveBusy(false)
    }
  }
  async function restoreProject() {
    setRestoreBusy(true)
    setNotice(null)
    try {
      await projectsApi.restore(id)
      setNotice({ tone: 'success', text: 'Project restored. Normal project actions are available again.' })
      project.reload()
    } catch (error) {
      setNotice({ tone: 'error', text: error instanceof Error ? error.message : 'The project could not be restored.' })
    } finally {
      setRestoreBusy(false)
    }
  }

  const createdLabel = projectData && !Number.isNaN(new Date(projectData.createdAt).getTime())
    ? new Date(projectData.createdAt).toLocaleDateString(undefined, { year: 'numeric', month: 'short', day: 'numeric' })
    : '—'
  const archivedLabel = projectData?.archivedAt && !Number.isNaN(new Date(projectData.archivedAt).getTime())
    ? new Date(projectData.archivedAt).toLocaleString(undefined, { year: 'numeric', month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit' })
    : null

  return <div className="app-page">
    <PageHeader eyebrow="BUILD / PROJECT DETAIL" title={projectData?.name || 'Project'} description="Project overview, team, contributions and controls. Every action is authorized by the backend." actions={<Link className="app-button secondary" to="/app/projects">All projects</Link>} />
    {notice && <p className={`app-notice ${notice.tone}`} role={notice.tone === 'error' ? 'alert' : 'status'}>{notice.text}</p>}
    {project.loading && <LoadingState label="Loading project" />}{project.error && <ErrorState error={project.error} onRetry={project.reload} />}
    {projectData && <>
      {editing && domains.data
        ? <section className="app-content-section"><h2 className="app-section-heading">Edit project</h2><ProjectForm project={projectData} domains={domains.data} defaultProgram={projectData.program} saving={saving} onCancel={() => setEditing(false)} onSubmit={saveProject} /></section>
        : <section className="project-detail-hero">
            <div className="project-detail-hero-top">
              <div>
                <div className="project-detail-meta">
                  <span>PROJECT {String(projectData.id).padStart(3, '0')}</span>
                  <StatusBadge value={projectData.status} />
                  <span>{projectData.program === 'FOUNDATION' ? 'Foundation' : 'Technical'}</span>
                  <span>·</span>
                  <span>{domainName}</span>
                </div>
                <h2>{projectData.name}</h2>
                <p className="project-detail-lede">{projectData.problem}</p>
                {projectData.technologies.length > 0 && <div className="app-project-tags">{projectData.technologies.map((tag) => <span key={tag}>{tag}</span>)}</div>}
              </div>
              <div className="app-project-actions">
                {canManage && <AppButton variant="secondary" onClick={() => setEditing(true)}>Edit project</AppButton>}
                {!membership && !archived && <AppButton disabled={saving} onClick={() => void action(() => projectsApi.join(id), 'Membership request submitted.')}>Request to join</AppButton>}
                {membership && membership.role !== 'OWNER' && projectData.createdBy !== user?.id && !archived && <AppButton variant="secondary" onClick={() => { if (window.confirm('Leave this project?')) void action(() => projectsApi.leave(id), 'You left the project.') }}>Leave project</AppButton>}
              </div>
            </div>
            <dl className="project-detail-stats">
              <div><dt>Program</dt><dd>{projectData.program === 'FOUNDATION' ? 'Foundation' : 'Technical'}</dd></div>
              <div><dt>Active members</dt><dd>{activeMembers} active / {projectData.expectedMembers} expected</dd></div>
              <div><dt>Team leader</dt><dd>{projectData.teamLeader?.fullName || 'Not registered'}</dd></div>
              <div><dt>Created</dt><dd>{createdLabel}</dd></div>
            </dl>
          </section>}

      {(archived || projectData.archivedAt) && <div className="project-archived-banner" role="status">
        This project is archived{archivedLabel ? ` since ${archivedLabel}` : ''}{projectData.archivedBy ? ` by administrator #${projectData.archivedBy}` : ''}. It is read-only, but memberships, tasks, GitHub history and verification records are preserved.
      </div>}

      <div className="project-detail-grid">
        <div className="project-panel-stack">
          <section className="project-panel">
            <h2>Overview</h2>
            <span className="project-field-label">Solution</span>
            <p>{projectData.solution}</p>
            {projectData.outcome && <><span className="project-field-label">Expected outcome</span><p>{projectData.outcome}</p></>}
            {projectData.reviewComment && <><span className="project-field-label">Review note</span><p>{projectData.reviewComment}</p></>}
          </section>
          <section className="project-panel">
            <h2>Requirements</h2>
            <span className="project-field-label">Required skills</span>
            <p>{projectData.requiredSkills.length ? projectData.requiredSkills.join(', ') : 'Not specified'}</p>
            <span className="project-field-label">Technologies</span>
            {projectData.technologies.length
              ? <div className="app-project-tags">{projectData.technologies.map((tag) => <span key={tag}>{tag}</span>)}</div>
              : <p>Not specified</p>}
          </section>
          <section className="project-panel">
            <h2>Project members</h2>
            {members.loading && <LoadingState label="Loading members" />}
            {members.error && <ErrorState error={members.error} onRetry={members.reload} />}
            {members.data && (members.data.length
              ? members.data.map((member) => <div className="app-member-line" key={member.id}>
                  <span><strong>{teamNameFor.get(member.userId) || `Kernel member #${member.userId}`}</strong> · {member.role.toLowerCase()}</span>
                  <StatusBadge value={member.status} />
                  {canManage && member.status === 'REQUESTED' && <span className="app-table-actions"><button className="app-button secondary" onClick={() => void action(() => projectsApi.approve(id, member.userId), 'Membership approved.')}>Approve</button><button className="app-button secondary" onClick={() => void action(() => projectsApi.reject(id, member.userId), 'Membership rejected.')}>Reject</button></span>}
                  {canManage && member.status === 'ACTIVE' && member.role !== 'OWNER' && member.userId !== user?.id && <button className="app-button app-danger-button" onClick={() => { if (window.confirm(`Remove member ${teamNameFor.get(member.userId) || `#${member.userId}`} from this project?`)) void action(() => projectsApi.removeMember(id, member.userId), 'Member removed.') }}>Remove</button>}
                </div>)
              : <EmptyState title="No member records">Membership requests and active members will appear here.</EmptyState>)}
          </section>
        </div>

        <div className="project-panel-stack">
          <section className="project-panel">
            <div className="app-section-title-row"><h2>Project team</h2>{canManageTeam && !editingTeam && <AppButton variant="secondary" onClick={() => { setNotice(null); setEditingTeam(true) }}>Edit team</AppButton>}</div>
            {editingTeam ? <ProjectTeamForm project={projectData} saving={teamSaving} onCancel={() => setEditingTeam(false)} onSubmit={saveTeam} /> : <>
              <span className="project-field-label">Team leader</span>
              {projectData.teamLeader
                ? <div className="app-member-line"><span><strong>{projectData.teamLeader.fullName}</strong> · {projectData.teamLeader.kernelId}</span><StatusBadge value={projectData.teamLeader.registered ? 'REGISTERED' : 'UNREGISTERED'} /></div>
                : <p className="app-muted">No team leader has been registered yet. Legacy projects stay usable; an authorized manager can add a team.</p>}
              <span className="project-field-label">Team members</span>
              {projectData.teamMembers.length
                ? projectData.teamMembers.map((member) => <div className="app-member-line" key={member.id}><span>{member.fullName} · {member.kernelId}</span><StatusBadge value={member.registered ? 'REGISTERED' : 'UNREGISTERED'} /></div>)
                : <p className="app-muted">No team members have been registered for this project.</p>}
            </>}
          </section>
          <section className="project-panel">
            <h2>GitHub readiness</h2>
            <p>Linked repositories feed commits, pull requests, issues and the contribution dashboard. Tokens are never sent to the browser.</p>
            <p className="app-muted">Manage repositories in the GitHub repositories section below. Only authorized project managers can link or unlink them.</p>
          </section>
        </div>
      </div>

      <ProjectGitHubPanel projectId={id} canManage={canManage} canVerify={canVerify} />
      <ProjectContributionDashboard projectId={id} canRefresh={canContribute} />

      {canReview && <section className="app-detail-section app-content-section"><h2 className="app-section-heading">Project review</h2><p>Review actions are checked by the backend against your role and domain assignment.</p><label className="app-field"><span>Review comment</span><textarea value={reviewComment} onChange={(event) => setReviewComment(event.target.value)} /></label><div className="app-project-actions app-review-actions">{['UNDER_REVIEW', 'APPROVE', 'CHANGES_REQUESTED', 'REJECT'].map((decision) => <button key={decision} className="app-button secondary" disabled={saving} onClick={() => void action(() => projectsApi.review(id, decision, reviewComment), `Review saved: ${decision.replaceAll('_', ' ').toLowerCase()}.`)}>{decision.replaceAll('_', ' ')}</button>)}</div></section>}

      {canArchive && <section className="app-danger-zone">
        <h2>Danger zone</h2>
        {archived
          ? <>
              <p>This project is archived and read-only. Restoring it re-enables normal project actions and returns it to its previous status{projectData.archivedFromStatus ? ` (${projectData.archivedFromStatus.replaceAll('_', ' ').toLowerCase()})` : ''}.</p>
              <button className="app-button secondary" type="button" disabled={restoreBusy} onClick={() => void restoreProject()}>{restoreBusy ? 'Restoring…' : 'Restore project'}</button>
            </>
          : <>
              <p><strong>Removing a project archives it; it does not permanently delete data.</strong> The project disappears from active listings and becomes read-only. Memberships, tasks, GitHub repository links, activity and contribution verification history are preserved. A Super Admin or domain lead can restore it later.</p>
              <button className="app-button app-danger-button" type="button" onClick={() => { setRemoveConfirmName(''); setRemoveError(null); setRemoveOpen(true) }}>Remove project</button>
            </>}
      </section>}
    </>}

    {removeOpen && projectData && <div className="app-dialog-backdrop">
      <div className="app-dialog" role="dialog" aria-modal="true" aria-labelledby="remove-project-title">
        <h2 id="remove-project-title">Remove project</h2>
        <p>You are about to archive <strong>{projectData.name}</strong>. This is a soft removal: the project row and all historical records remain in the database, but the project leaves active listings and rejects further changes until restored.</p>
        <p>Type the project name to confirm.</p>
        <label className="app-field"><span>Project name</span><input value={removeConfirmName} onChange={(event) => setRemoveConfirmName(event.target.value)} autoFocus /></label>
        {removeError && <p className="app-notice error" role="alert">{removeError}</p>}
        <div className="app-dialog-actions">
          <button className="app-button secondary" type="button" onClick={() => setRemoveOpen(false)} disabled={removeBusy}>Cancel</button>
          <button className="app-button app-danger-button" type="button" disabled={removeBusy || removeConfirmName.trim() !== projectData.name} onClick={() => void removeProject()}>{removeBusy ? 'Removing…' : 'Remove project'}</button>
        </div>
      </div>
    </div>}
  </div>
}
