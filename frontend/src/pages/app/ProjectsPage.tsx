import { useCallback, useMemo, useState } from 'react'
import { useLocation } from 'react-router-dom'
import { domainsApi } from '../../api/domains'
import { projectsApi, type ProjectFilters } from '../../api/projects'
import type { Project } from '../../api/types'
import { useAuth } from '../../app/useAuth'
import ProjectCard from '../../components/app/ProjectCard'
import ProjectForm from '../../components/app/ProjectForm'
import { EmptyState, ErrorState, LoadingState, PageHeader } from '../../components/app/AppUI'
import { useRemoteData } from '../../hooks/useRemoteData'

const statuses = ['PROPOSED', 'UNDER_REVIEW', 'CHANGES_REQUESTED', 'APPROVED', 'ACTIVE', 'PAUSED', 'COMPLETED', 'ARCHIVED', 'REJECTED']

interface Notice { tone: 'success' | 'error'; text: string }

export default function ProjectsPage() {
  const { user } = useAuth()
  const location = useLocation()
  const [filters, setFilters] = useState<ProjectFilters>({})
  const [showCreate, setShowCreate] = useState(false)
  const [createBusy, setCreateBusy] = useState(false)
  const [joiningId, setJoiningId] = useState<number | null>(null)
  const [notice, setNotice] = useState<Notice | null>(() => {
    const text = (location.state as { notice?: string } | null)?.notice
    return text ? { tone: 'success', text } : null
  })
  const filterKey = useMemo(() => JSON.stringify(filters), [filters])
  const load = useCallback((signal: AbortSignal) => projectsApi.list(filters, signal), [filters])
  const domainLoad = useCallback((signal: AbortSignal) => domainsApi.list(signal), [])
  const projects = useRemoteData(`projects-${filterKey}`, load)
  const domains = useRemoteData('domains-for-projects', domainLoad)
  const archivedView = filters.status === 'ARCHIVED'
  const hasFilters = Boolean(filters.q || filters.domainId || filters.status || filters.program)

  const change = (field: keyof ProjectFilters, value: string) => setFilters((current) => ({
    ...current,
    [field]: value ? field === 'domainId' ? Number(value) : value : undefined,
  }))

  function clearFilters() {
    setFilters({})
    setNotice(null)
  }

  function toggleArchivedView() {
    setFilters((current) => ({ ...current, status: archivedView ? undefined : 'ARCHIVED' }))
    setNotice(null)
  }

  async function create(request: Parameters<typeof projectsApi.create>[0]) {
    setCreateBusy(true)
    try {
      await projectsApi.create(request)
      setShowCreate(false)
      setNotice({ tone: 'success', text: 'Project created and submitted in proposed status.' })
      projects.reload()
    } finally {
      setCreateBusy(false)
    }
  }

  async function join(project: Project) {
    setNotice(null)
    setJoiningId(project.id)
    try {
      await projectsApi.join(project.id)
      setNotice({ tone: 'success', text: `Membership request submitted for ${project.name}.` })
      projects.reload()
    } catch (error) {
      setNotice({ tone: 'error', text: error instanceof Error ? error.message : 'Could not request membership.' })
    } finally {
      setJoiningId(null)
    }
  }

  const domainName = (domainId: number) => domains.data?.find((domain) => domain.id === domainId)?.name || 'Unassigned domain'

  return <div className="app-page">
    <PageHeader
      eyebrow="BUILD / PROJECTS"
      title="Projects"
      description="Browse project records, register interest, and follow the work happening across domains. Actions follow your server-side permissions."
      actions={<button className="app-button primary" type="button" onClick={() => { setNotice(null); setShowCreate(!showCreate) }}>{showCreate ? 'Close form' : 'Create project'}</button>}
    />

    {notice && <p className={`app-notice ${notice.tone}`} role={notice.tone === 'error' ? 'alert' : 'status'}>{notice.text}</p>}

    {showCreate && domains.data && <section className="app-content-section"><h2 className="app-section-heading">Create a project</h2><ProjectForm domains={domains.data} defaultProgram={user?.program || 'TECHNICAL'} saving={createBusy} onCancel={() => setShowCreate(false)} onSubmit={create} /></section>}

    <section className="project-filter-bar" aria-label="Project filters">
      <label className="app-field project-search-field">
        <span>Search projects</span>
        <input value={filters.q || ''} onChange={(event) => change('q', event.target.value)} placeholder="Search by name or description" />
      </label>
      <label className="app-field">
        <span>Domain</span>
        <select value={filters.domainId || ''} onChange={(event) => change('domainId', event.target.value)}>
          <option value="">All domains</option>
          {domains.data?.map((domain) => <option key={domain.id} value={domain.id}>{domain.name}</option>)}
        </select>
      </label>
      <label className="app-field">
        <span>Status</span>
        <select value={filters.status || ''} onChange={(event) => change('status', event.target.value)}>
          <option value="">All active statuses</option>
          {statuses.map((status) => <option key={status} value={status}>{status.replaceAll('_', ' ')}</option>)}
        </select>
      </label>
      <label className="app-field">
        <span>Program</span>
        <select value={filters.program || ''} onChange={(event) => change('program', event.target.value)}>
          <option value="">All programs</option>
          <option value="TECHNICAL">Technical</option>
          <option value="FOUNDATION">Foundation</option>
        </select>
      </label>
      <div className="project-filter-actions">
        <button className="app-button secondary" type="button" onClick={clearFilters} disabled={!hasFilters}>Clear filters</button>
        <button className={`app-button ${archivedView ? 'primary' : 'quiet'}`} type="button" aria-pressed={archivedView} onClick={toggleArchivedView}>{archivedView ? 'Back to active' : 'View archived'}</button>
      </div>
    </section>

    {projects.data && <div className="project-results-summary" role="status">
      <span>{projects.data.length} {projects.data.length === 1 ? 'project' : 'projects'}{archivedView ? ' archived' : ''}</span>
      {hasFilters && !archivedView && <span>Filtered results</span>}
    </div>}

    {projects.loading && <LoadingState label={archivedView ? 'Loading archived projects' : 'Loading projects'} />}
    {projects.error && <ErrorState error={projects.error} onRetry={projects.reload} />}
    {projects.data && (projects.data.length
      ? <div className="project-grid">{projects.data.map((project) => <ProjectCard key={project.id} project={project} domainName={domainName(project.domainId)} currentUserId={user?.id} joiningId={joiningId} onJoin={(item) => void join(item)} />)}</div>
      : <EmptyState
          title={archivedView ? 'No archived projects' : hasFilters ? 'No projects match these filters' : 'No projects yet'}
          action={hasFilters ? <button className="app-button secondary" type="button" onClick={clearFilters}>Clear filters</button> : undefined}
        >
          {archivedView
            ? 'Archived projects will appear here after an authorized administrator removes one.'
            : hasFilters
              ? 'Try a different search term, domain, status, or program.'
              : 'Projects created by the community will appear here once they are registered.'}
        </EmptyState>)}
  </div>
}
