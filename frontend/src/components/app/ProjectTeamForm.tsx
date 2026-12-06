import { useState, type FormEvent } from 'react'
import type { Project, ProjectTeamMemberInput, ProjectTeamRequest } from '../../api/types'
import { AppButton } from './AppUI'

type Props = {
  project: Project
  saving: boolean
  onCancel: () => void
  onSubmit: (request: ProjectTeamRequest) => Promise<void>
}

const emailPattern = /^[^@\s]+@[^@\s]+\.[^@\s]+$/

export default function ProjectTeamForm({ project, saving, onCancel, onSubmit }: Props) {
  const [leaderName, setLeaderName] = useState(project.teamLeader?.fullName || '')
  const [leaderKernelId, setLeaderKernelId] = useState(project.teamLeader?.kernelId || '')
  const [members, setMembers] = useState<ProjectTeamMemberInput[]>(
    project.teamMembers.map((member) => ({ fullName: member.fullName, kernelId: member.kernelId })),
  )
  const [error, setError] = useState<string | null>(null)

  function addMember() {
    setMembers((current) => [...current, { fullName: '', kernelId: '' }])
  }

  function updateMember(index: number, field: keyof ProjectTeamMemberInput, value: string) {
    setMembers((current) => current.map((member, position) => position === index ? { ...member, [field]: value } : member))
  }

  function removeMember(index: number) {
    setMembers((current) => current.filter((_, position) => position !== index))
  }

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); setError(null)

    const normalizedLeaderName = leaderName.trim()
    const normalizedLeaderKernelId = leaderKernelId.trim().toLowerCase()
    if (!normalizedLeaderName || !normalizedLeaderKernelId) {
      setError('Enter the team leader’s full name and registered Kernel email.')
      return
    }
    if (!emailPattern.test(normalizedLeaderKernelId)) {
      setError('Enter a valid Kernel email for the team leader.')
      return
    }

    const seen = new Set<string>([normalizedLeaderKernelId])
    const normalizedMembers: ProjectTeamMemberInput[] = []
    for (const member of members) {
      const fullName = member.fullName.trim()
      const kernelId = member.kernelId.trim().toLowerCase()
      if (!fullName && !kernelId) continue
      if (!fullName || !kernelId) {
        setError('Enter a full name and Kernel ID for every team member, or remove the empty row.')
        return
      }
      if (!emailPattern.test(kernelId)) {
        setError(`Enter a valid Kernel email for ${fullName}.`)
        return
      }
      if (seen.has(kernelId)) {
        setError(`Duplicate team member Kernel ID: ${kernelId}`)
        return
      }
      seen.add(kernelId)
      normalizedMembers.push({ fullName, kernelId })
    }

    try {
      await onSubmit({
        teamLeader: { fullName: normalizedLeaderName, kernelId: normalizedLeaderKernelId },
        teamMembers: normalizedMembers,
      })
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : 'The project team could not be saved.')
    }
  }

  return <form className="app-form app-card" onSubmit={(event) => void submit(event)}>
    <fieldset className="app-fieldset">
      <legend>Team leader</legend>
      <p className="span-2 app-muted">Exactly one team leader. The Kernel email must belong to an active registered account.</p>
      <div className="app-field"><label htmlFor="team-leader-name">Team leader full name *</label><input id="team-leader-name" required maxLength={100} value={leaderName} onChange={(event) => setLeaderName(event.target.value)} /></div>
      <div className="app-field"><label htmlFor="team-leader-kernel">Team leader Kernel ID (email) *</label><input id="team-leader-kernel" type="email" required maxLength={255} value={leaderKernelId} onChange={(event) => setLeaderKernelId(event.target.value)} /></div>
    </fieldset>

    <fieldset className="app-fieldset">
      <legend>Team members</legend>
      <p className="span-2 app-muted">Registered Kernel emails are linked to accounts. Unregistered emails are recorded for the team but cannot act for the project.</p>
      {members.map((member, index) => <div className="app-team-member span-2" key={index}>
        <div className="app-field"><label htmlFor={`team-member-name-${index}`}>Member full name *</label><input id={`team-member-name-${index}`} required maxLength={100} value={member.fullName} onChange={(event) => updateMember(index, 'fullName', event.target.value)} /></div>
        <div className="app-field"><label htmlFor={`team-member-kernel-${index}`}>Member Kernel ID (email) *</label><input id={`team-member-kernel-${index}`} type="email" required maxLength={255} value={member.kernelId} onChange={(event) => updateMember(index, 'kernelId', event.target.value)} /></div>
        <button type="button" className="app-button app-danger-button" onClick={() => removeMember(index)}>Remove</button>
      </div>)}
      <div className="span-2"><AppButton type="button" variant="secondary" onClick={addMember}>Add team member</AppButton></div>
    </fieldset>

    {error && <p className="app-notice error span-2" role="alert">{error}</p>}
    <div className="app-form-actions"><AppButton type="submit" disabled={saving}>{saving ? 'Saving…' : 'Save team'}</AppButton><AppButton type="button" variant="secondary" onClick={onCancel}>Cancel</AppButton></div>
  </form>
}
