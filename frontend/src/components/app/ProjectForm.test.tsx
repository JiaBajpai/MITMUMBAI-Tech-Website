import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import type { Domain, Project, ProjectRequest } from '../../api/types'
import ProjectForm from './ProjectForm'

const domains: Domain[] = [
  { id: 1, name: 'General', description: 'Club-wide', displayOrder: 1, studentAssignable: false },
  { id: 2, name: 'Frontend', description: 'Web UI', displayOrder: 2, studentAssignable: true },
]

const existingProject: Project = {
  id: 7,
  name: 'Existing Project',
  domainId: 2,
  status: 'ACTIVE',
  program: 'TECHNICAL',
  problem: 'Problem',
  solution: 'Solution',
  technologies: ['React'],
  requiredSkills: ['TypeScript'],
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
  teamLeader: null,
  teamMembers: [],
  permissions: { canManage: true, canReview: false, canVerifyContributions: false, canManageTeam: true, canContribute: true, canArchive: false, isCreator: true, isTeamLeader: false },
}

function renderForm(project?: Project) {
  const onSubmit = vi.fn<(request: ProjectRequest) => Promise<void>>().mockResolvedValue(undefined)
  const { container } = render(
    <ProjectForm
      domains={domains}
      project={project}
      defaultProgram="TECHNICAL"
      saving={false}
      onCancel={() => {}}
      onSubmit={onSubmit}
    />,
  )
  return { onSubmit, container }
}

async function fillRequiredFields(user: ReturnType<typeof userEvent.setup>) {
  await user.type(screen.getByLabelText(/Project name/), 'Kernel Project')
  await user.selectOptions(screen.getByLabelText(/Domain/), '2')
  await user.type(screen.getByLabelText(/Problem/), 'A real problem')
  await user.type(screen.getByLabelText(/Solution/), 'A real solution')
}

describe('ProjectForm team registration', () => {
  it('collects a leader and multiple members and normalizes the team on submit', async () => {
    const user = userEvent.setup()
    const { onSubmit, container } = renderForm()
    await fillRequiredFields(user)

    await user.type(screen.getByLabelText(/Team leader full name/), 'Prof. R. Iyer')
    await user.type(screen.getByLabelText(/Team leader Kernel ID/), 'Faculty@Kernel.ac.in')

    await user.click(screen.getByRole('button', { name: 'Add team member' }))
    await user.type(screen.getByLabelText(/Member full name/), 'Outside Person')
    await user.type(screen.getByLabelText(/Member Kernel ID/), 'Outside@Example.test')

    fireEvent.submit(container.querySelector('form')!)

    await waitFor(() => expect(onSubmit).toHaveBeenCalledTimes(1))
    expect(onSubmit.mock.calls[0][0].team).toEqual({
      teamLeader: { fullName: 'Prof. R. Iyer', kernelId: 'faculty@kernel.ac.in' },
      teamMembers: [{ fullName: 'Outside Person', kernelId: 'outside@example.test' }],
    })
  })

  it('requires a team leader before submitting', async () => {
    const user = userEvent.setup()
    const { onSubmit, container } = renderForm()
    await fillRequiredFields(user)

    fireEvent.submit(container.querySelector('form')!)

    expect(await screen.findByText(/Enter the team leader’s full name and registered Kernel email/)).toBeInTheDocument()
    expect(onSubmit).not.toHaveBeenCalled()
  })

  it('rejects duplicate Kernel IDs within the team', async () => {
    const user = userEvent.setup()
    const { onSubmit, container } = renderForm()
    await fillRequiredFields(user)

    await user.type(screen.getByLabelText(/Team leader full name/), 'Prof. R. Iyer')
    await user.type(screen.getByLabelText(/Team leader Kernel ID/), 'faculty@kernel.ac.in')
    await user.click(screen.getByRole('button', { name: 'Add team member' }))
    await user.type(screen.getByLabelText(/Member full name/), 'Prof. R. Iyer')
    await user.type(screen.getByLabelText(/Member Kernel ID/), 'faculty@kernel.ac.in')

    fireEvent.submit(container.querySelector('form')!)

    expect(await screen.findByText(/Duplicate team member Kernel ID/)).toBeInTheDocument()
    expect(onSubmit).not.toHaveBeenCalled()
  })

  it('rejects a malformed member Kernel ID', async () => {
    const user = userEvent.setup()
    const { onSubmit, container } = renderForm()
    await fillRequiredFields(user)

    await user.type(screen.getByLabelText(/Team leader full name/), 'Prof. R. Iyer')
    await user.type(screen.getByLabelText(/Team leader Kernel ID/), 'faculty@kernel.ac.in')
    await user.click(screen.getByRole('button', { name: 'Add team member' }))
    await user.type(screen.getByLabelText(/Member full name/), 'Outside Person')
    await user.type(screen.getByLabelText(/Member Kernel ID/), 'not-an-email')

    fireEvent.submit(container.querySelector('form')!)

    expect(await screen.findByText(/Enter a valid Kernel email for Outside Person/)).toBeInTheDocument()
    expect(onSubmit).not.toHaveBeenCalled()
  })

  it('adds and removes member rows', async () => {
    const user = userEvent.setup()
    renderForm()

    await user.click(screen.getByRole('button', { name: 'Add team member' }))
    expect(screen.getByLabelText(/Member full name/)).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'Remove' }))
    expect(screen.queryByLabelText(/Member full name/)).not.toBeInTheDocument()
  })

  it('does not collect a team when editing an existing project', () => {
    renderForm(existingProject)
    expect(screen.queryByText('Team leader')).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Add team member' })).not.toBeInTheDocument()
  })
})
