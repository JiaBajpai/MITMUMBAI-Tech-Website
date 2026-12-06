import { useState, type FormEvent } from 'react'
import type { Domain, Project, ProjectRequest, ProjectTeamMemberInput, ProjectTeamRequest } from '../../api/types'
import { AppButton } from './AppUI'

type Props = { domains: Domain[]; project?: Project; saving: boolean; onCancel: () => void; onSubmit: (request: ProjectRequest) => Promise<void>; defaultProgram: string }

const emailPattern = /^[^@\s]+@[^@\s]+\.[^@\s]+$/

export default function ProjectForm({ domains, project, saving, onCancel, onSubmit, defaultProgram }: Props) {
  const [name, setName] = useState(project?.name || '')
  const [domainId, setDomainId] = useState(project ? String(project.domainId) : '')
  const [program, setProgram] = useState<'TECHNICAL' | 'FOUNDATION'>(project?.program === 'FOUNDATION' || defaultProgram === 'FOUNDATION' ? 'FOUNDATION' : 'TECHNICAL')
  const [problem, setProblem] = useState(project?.problem || '')
  const [solution, setSolution] = useState(project?.solution || '')
  const [technologies, setTechnologies] = useState(project?.technologies.join(', ') || '')
  const [requiredSkills, setRequiredSkills] = useState(project?.requiredSkills.join(', ') || '')
  const [expectedMembers, setExpectedMembers] = useState(String(project?.expectedMembers || 2))
  const [outcome, setOutcome] = useState(project?.outcome || '')
  const [teamLeaderName, setTeamLeaderName] = useState('')
  const [teamLeaderKernelId, setTeamLeaderKernelId] = useState('')
  const [teamMembers, setTeamMembers] = useState<ProjectTeamMemberInput[]>([])
  const [error, setError] = useState<string | null>(null)

  function addMember() {
    setTeamMembers((current) => [...current, { fullName: '', kernelId: '' }])
  }

  function updateMember(index: number, field: keyof ProjectTeamMemberInput, value: string) {
    setTeamMembers((current) => current.map((member, position) => position === index ? { ...member, [field]: value } : member))
  }

  function removeMember(index: number) {
    setTeamMembers((current) => current.filter((_, position) => position !== index))
  }

  function buildTeam(): ProjectTeamRequest | Error | undefined {
    // Team registration is collected when creating a project. Existing projects
    // use the dedicated team editor so a team leader can update it without
    // needing full project-management authority.
    if (project) return undefined

    const leaderName = teamLeaderName.trim()
    const leaderKernelId = teamLeaderKernelId.trim().toLowerCase()
    if (!leaderName || !leaderKernelId) {
      return new Error('Enter the team leader’s full name and registered Kernel email.')
    }
    if (!emailPattern.test(leaderKernelId)) {
      return new Error('Enter a valid Kernel email for the team leader.')
    }

    const seen = new Set<string>([leaderKernelId])
    const normalizedMembers: ProjectTeamMemberInput[] = []
    for (const member of teamMembers) {
      const fullName = member.fullName.trim()
      const kernelId = member.kernelId.trim().toLowerCase()
      if (!fullName && !kernelId) continue
      if (!fullName || !kernelId) {
        return new Error('Enter a full name and Kernel ID for every team member, or remove the empty row.')
      }
      if (!emailPattern.test(kernelId)) {
        return new Error(`Enter a valid Kernel email for ${fullName}.`)
      }
      if (seen.has(kernelId)) {
        return new Error(`Duplicate team member Kernel ID: ${kernelId}`)
      }
      seen.add(kernelId)
      normalizedMembers.push({ fullName, kernelId })
    }

    return {
      teamLeader: { fullName: leaderName, kernelId: leaderKernelId },
      teamMembers: normalizedMembers,
    }
  }

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); setError(null)
    if (!name.trim() || !problem.trim() || !solution.trim() || !domainId || Number(expectedMembers) < 1) {
      setError('Complete the required fields and choose a positive team size.')
      return
    }

    const team = buildTeam()
    if (team instanceof Error) {
      setError(team.message)
      return
    }

    const split = (value: string) => value.split(',').map((part) => part.trim()).filter(Boolean)
    try {
      await onSubmit({
        name: name.trim(),
        domainId: Number(domainId),
        program,
        problem: problem.trim(),
        solution: solution.trim(),
        technologies: split(technologies),
        requiredSkills: split(requiredSkills),
        expectedMembers: Number(expectedMembers),
        outcome: outcome.trim() || undefined,
        team,
      })
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : 'Project could not be saved.')
    }
  }

  return <form className="app-form app-card" onSubmit={(event) => void submit(event)}>
    <div className="app-field"><label htmlFor="project-name">Project name *</label><input id="project-name" required maxLength={160} value={name} onChange={(event) => setName(event.target.value)} /></div>
    <div className="app-field"><label htmlFor="project-domain">Domain *</label><select id="project-domain" required value={domainId} onChange={(event) => setDomainId(event.target.value)}><option value="">Choose domain</option>{domains.map((domain) => <option key={domain.id} value={domain.id}>{domain.name}</option>)}</select></div>
    <div className="app-field"><label htmlFor="project-program">Program *</label><select id="project-program" value={program} onChange={(event) => setProgram(event.target.value as 'TECHNICAL' | 'FOUNDATION')}><option value="TECHNICAL">Technical</option><option value="FOUNDATION">Foundation</option></select></div>
    <div className="app-field"><label htmlFor="project-team-size">Expected members *</label><input id="project-team-size" type="number" min="1" required value={expectedMembers} onChange={(event) => setExpectedMembers(event.target.value)} /></div>
    <div className="app-field span-2"><label htmlFor="project-problem">Problem *</label><textarea id="project-problem" required value={problem} onChange={(event) => setProblem(event.target.value)} /></div>
    <div className="app-field span-2"><label htmlFor="project-solution">Solution *</label><textarea id="project-solution" required value={solution} onChange={(event) => setSolution(event.target.value)} /></div>
    <div className="app-field"><label htmlFor="project-tech">Technologies, comma separated</label><input id="project-tech" value={technologies} onChange={(event) => setTechnologies(event.target.value)} /></div>
    <div className="app-field"><label htmlFor="project-skills">Required skills, comma separated</label><input id="project-skills" value={requiredSkills} onChange={(event) => setRequiredSkills(event.target.value)} /></div>
    <div className="app-field span-2"><label htmlFor="project-outcome">Expected outcome</label><textarea id="project-outcome" value={outcome} onChange={(event) => setOutcome(event.target.value)} /></div>

    {!project && <fieldset className="app-fieldset">
      <legend>Team leader</legend>
      <p className="span-2 app-muted">A project has exactly one team leader. Use the leader’s registered Kernel email so the account can be verified.</p>
      <div className="app-field"><label htmlFor="project-leader-name">Team leader full name *</label><input id="project-leader-name" required maxLength={100} value={teamLeaderName} onChange={(event) => setTeamLeaderName(event.target.value)} /></div>
      <div className="app-field"><label htmlFor="project-leader-kernel">Team leader Kernel ID (email) *</label><input id="project-leader-kernel" type="email" required maxLength={255} value={teamLeaderKernelId} onChange={(event) => setTeamLeaderKernelId(event.target.value)} /></div>
    </fieldset>}

    {!project && <fieldset className="app-fieldset">
      <legend>Team members</legend>
      <p className="span-2 app-muted">Add members with their full name and Kernel email. Registered emails are linked to their accounts; unregistered emails are recorded without account access.</p>
      {teamMembers.map((member, index) => <div className="app-team-member span-2" key={index}>
        <div className="app-field"><label htmlFor={`project-member-name-${index}`}>Member full name *</label><input id={`project-member-name-${index}`} required maxLength={100} value={member.fullName} onChange={(event) => updateMember(index, 'fullName', event.target.value)} /></div>
        <div className="app-field"><label htmlFor={`project-member-kernel-${index}`}>Member Kernel ID (email) *</label><input id={`project-member-kernel-${index}`} type="email" required maxLength={255} value={member.kernelId} onChange={(event) => updateMember(index, 'kernelId', event.target.value)} /></div>
        <button type="button" className="app-button app-danger-button" onClick={() => removeMember(index)}>Remove</button>
      </div>)}
      <div className="span-2"><AppButton type="button" variant="secondary" onClick={addMember}>Add team member</AppButton></div>
    </fieldset>}

    {error && <p className="app-notice error span-2" role="alert">{error}</p>}
    <div className="app-form-actions"><AppButton type="submit" disabled={saving}>{saving ? 'Saving…' : project ? 'Save changes' : 'Create project'}</AppButton><AppButton type="button" variant="secondary" onClick={onCancel}>Cancel</AppButton></div>
  </form>
}
