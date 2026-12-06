import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import type { Project, ProjectTeamRequest } from '../../api/types'
import ProjectTeamForm from './ProjectTeamForm'

const project: Project = {
  id: 11,
  name: 'Team Project',
  domainId: 2,
  status: 'ACTIVE',
  program: 'TECHNICAL',
  problem: 'Problem',
  solution: 'Solution',
  technologies: [],
  requiredSkills: [],
  expectedMembers: 3,
  outcome: null,
  createdBy: 1,
  approvedBy: null,
  reviewComment: null,
  archivedAt: null,
  archivedBy: null,
  archivedFromStatus: null,
  createdAt: '2026-12-01T10:00:00Z',
  updatedAt: '2026-12-01T10:00:00Z',
  members: [],
  teamLeader: { id: 1, userId: 5, fullName: 'Prof. R. Iyer', kernelId: 'faculty@kernel.ac.in', role: 'LEADER', registered: true, createdAt: '2026-12-01T10:00:00Z' },
  teamMembers: [{ id: 2, userId: null, fullName: 'Outside Person', kernelId: 'outside@example.test', role: 'MEMBER', registered: false, createdAt: '2026-12-01T10:00:00Z' }],
  permissions: { canManage: true, canReview: false, canVerifyContributions: false, canManageTeam: true, canContribute: true, canArchive: false, isCreator: true, isTeamLeader: false },
}

function renderForm(current: Project = project) {
  const onSubmit = vi.fn<(request: ProjectTeamRequest) => Promise<void>>().mockResolvedValue(undefined)
  const { container } = render(
    <ProjectTeamForm project={current} saving={false} onCancel={() => {}} onSubmit={onSubmit} />,
  )
  return { onSubmit, container }
}

describe('ProjectTeamForm', () => {
  it('prefills the existing leader and members and saves them again', async () => {
    const { onSubmit, container } = renderForm()
    expect(screen.getByLabelText(/Team leader full name/)).toHaveValue('Prof. R. Iyer')
    expect(screen.getByLabelText(/Team leader Kernel ID/)).toHaveValue('faculty@kernel.ac.in')
    expect(screen.getByLabelText(/Member full name/)).toHaveValue('Outside Person')

    fireEvent.submit(container.querySelector('form')!)

    await waitFor(() => expect(onSubmit).toHaveBeenCalledTimes(1))
    expect(onSubmit.mock.calls[0][0]).toEqual({
      teamLeader: { fullName: 'Prof. R. Iyer', kernelId: 'faculty@kernel.ac.in' },
      teamMembers: [{ fullName: 'Outside Person', kernelId: 'outside@example.test' }],
    })
  })

  it('supports populating a team for a legacy project with no leader', async () => {
    const user = userEvent.setup()
    const legacy: Project = { ...project, teamLeader: null, teamMembers: [] }
    const { onSubmit, container } = renderForm(legacy)
    expect(screen.getByLabelText(/Team leader full name/)).toHaveValue('')

    await user.type(screen.getByLabelText(/Team leader full name/), 'Alex Thomas')
    await user.type(screen.getByLabelText(/Team leader Kernel ID/), 'student@kernel.ac.in')
    fireEvent.submit(container.querySelector('form')!)

    await waitFor(() => expect(onSubmit).toHaveBeenCalledTimes(1))
    expect(onSubmit.mock.calls[0][0].teamLeader).toEqual({ fullName: 'Alex Thomas', kernelId: 'student@kernel.ac.in' })
  })

  it('requires a leader before saving', async () => {
    const user = userEvent.setup()
    const legacy: Project = { ...project, teamLeader: null, teamMembers: [] }
    const { onSubmit, container } = renderForm(legacy)
    fireEvent.submit(container.querySelector('form')!)
    expect(await screen.findByText(/Enter the team leader’s full name and registered Kernel email/)).toBeInTheDocument()
    expect(onSubmit).not.toHaveBeenCalled()

    await user.type(screen.getByLabelText(/Team leader full name/), 'Alex Thomas')
    fireEvent.submit(container.querySelector('form')!)
    expect(await screen.findByText(/Enter the team leader’s full name and registered Kernel email/)).toBeInTheDocument()
    expect(onSubmit).not.toHaveBeenCalled()
  })

  it('rejects duplicate member Kernel IDs', async () => {
    const user = userEvent.setup()
    const { onSubmit, container } = renderForm()
    await user.clear(screen.getByLabelText(/Member Kernel ID/))
    await user.type(screen.getByLabelText(/Member Kernel ID/), 'faculty@kernel.ac.in')
    fireEvent.submit(container.querySelector('form')!)

    expect(await screen.findByText(/Duplicate team member Kernel ID/)).toBeInTheDocument()
    expect(onSubmit).not.toHaveBeenCalled()
  })

  it('adds and removes member rows', async () => {
    const user = userEvent.setup()
    renderForm()
    await user.click(screen.getByRole('button', { name: 'Add team member' }))
    expect(screen.getAllByLabelText(/Member full name/)).toHaveLength(2)
    await user.click(screen.getAllByRole('button', { name: 'Remove' })[1])
    expect(screen.getAllByLabelText(/Member full name/)).toHaveLength(1)
  })
})
