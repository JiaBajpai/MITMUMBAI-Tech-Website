import { Link } from 'react-router-dom'
import type { Project } from '../../api/types'
import { StatusBadge } from './AppUI'

interface ProjectCardProps {
  project: Project
  domainName: string
  currentUserId?: number
  joiningId: number | null
  onJoin: (project: Project) => void
}

export default function ProjectCard({ project, domainName, currentUserId, joiningId, onJoin }: ProjectCardProps) {
  const archived = project.status === 'ARCHIVED'
  const activeMembers = project.members.filter((member) => member.status === 'ACTIVE').length
  const membership = project.members.find((member) => member.userId === currentUserId)
  const joining = joiningId === project.id
  const created = new Date(project.createdAt)

  return <article className={`project-card${archived ? ' is-archived' : ''}`}>
    <div className="project-card-top">
      <span className="project-card-domain">{domainName}</span>
      <StatusBadge value={project.status} />
    </div>
    <h2 className="project-card-title"><Link to={`/app/projects/${project.id}`}>{project.name}</Link></h2>
    <p className="project-card-description">{project.problem}</p>
    {project.technologies.length > 0 && <div className="project-card-tags">{project.technologies.slice(0, 4).map((tag) => <span key={tag}>{tag}</span>)}</div>}
    <dl className="project-card-stats">
      <div><dt>Program</dt><dd>{project.program === 'FOUNDATION' ? 'Foundation' : 'Technical'}</dd></div>
      <div><dt>Team</dt><dd>{activeMembers} active / {project.expectedMembers} expected</dd></div>
      <div><dt>Leader</dt><dd>{project.teamLeader?.fullName || 'Not registered'}</dd></div>
    </dl>
    <div className="project-card-footer">
      <Link className="project-card-link" to={`/app/projects/${project.id}`}>View project <span aria-hidden="true">→</span></Link>
      {archived
        ? <span className="project-card-archived-note">Archived · read-only</span>
        : membership
          ? <StatusBadge value={membership.status} />
          : <button className="app-button secondary" type="button" disabled={joining} onClick={() => onJoin(project)}>{joining ? 'Requesting…' : 'Request to join'}</button>}
    </div>
    {!Number.isNaN(created.getTime()) && <p className="project-card-created">Created {created.toLocaleDateString(undefined, { year: 'numeric', month: 'short', day: 'numeric' })}</p>}
  </article>
}
