import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { domainsApi } from '../../api/domains'
import { projectsApi } from '../../api/projects'
import type { Project } from '../../api/types'
import ProjectDetailPage from './ProjectDetailPage'

vi.mock('../../api/projects', () => ({
  projectsApi: {
    get: vi.fn(),
    members: vi.fn(),
    join: vi.fn(),
    leave: vi.fn(),
    review: vi.fn(),
    update: vi.fn(),
    updateTeam: vi.fn(),
    approve: vi.fn(),
    reject: vi.fn(),
    removeMember: vi.fn(),
    remove: vi.fn(),
    restore: vi.fn(),
  },
}))
vi.mock('../../api/domains', () => ({ domainsApi: { list: vi.fn() } }))
vi.mock('../../app/useAuth', () => ({
  useAuth: () => ({ user: { id: 9, name: 'Reader', email: 'reader@kernel.ac.in', program: 'TECHNICAL', roles: ['STUDENT'] } }),
}))
vi.mock('../../components/app/ProjectGitHubPanel', () => ({
  default: ({ canManage, canVerify }: { canManage: boolean; canVerify: boolean }) => <div>GitHub panel: manage={String(canManage)} verify={String(canVerify)}</div>,
}))
vi.mock('../../components/app/ProjectContributionDashboard', () => ({
  default: () => <div>Contribution dashboard</div>,
}))

const api = vi.mocked(projectsApi)
const domains = vi.mocked(domainsApi)

const domain = { id: 2, name: 'Backend', description: 'Server systems', displayOrder: 1, studentAssignable: true }

function project(overrides: Partial<Project> = {}): Project {
  return {
    id: 42,
    name: 'Alpha Platform',
    domainId: 2,
    status: 'ACTIVE',
    program: 'TECHNICAL',
    problem: 'Build an internal platform for tracking project delivery.',
    solution: 'Server-rendered dashboards with audited workflows.',
    technologies: ['Java', 'Postgres'],
    requiredSkills: ['REST'],
    expectedMembers: 4,
    outcome: 'A single delivery view.',
    createdBy: 1,
    approvedBy: 2,
    reviewComment: null,
    archivedAt: null,
    archivedBy: null,
    archivedFromStatus: null,
    createdAt: '2026-01-02T10:00:00Z',
    updatedAt: '2026-01-03T10:00:00Z',
    members: [{ id: 1, projectId: 42, userId: 1, role: 'OWNER', status: 'ACTIVE', reviewedBy: 1, createdAt: '2026-01-02T10:00:00Z' }],
    teamLeader: { id: 1, userId: 3, fullName: 'Prof. R. Iyer', kernelId: 'faculty@kernel.ac.in', role: 'LEADER', registered: true, createdAt: '2026-01-02T10:00:00Z' },
    teamMembers: [{ id: 2, userId: 5, fullName: 'Alex Thomas', kernelId: 'student@kernel.ac.in', role: 'MEMBER', registered: true, createdAt: '2026-01-02T10:00:00Z' }],
    permissions: { canManage: true, canReview: true, canVerifyContributions: false, canManageTeam: true, canContribute: true, canArchive: true, isCreator: false, isTeamLeader: false },
    ...overrides,
  }
}

function renderPage() {
  return render(<MemoryRouter initialEntries={['/app/projects/42']}>
    <Routes>
      <Route path="/app/projects/:id" element={<ProjectDetailPage />} />
      <Route path="/app/projects" element={<div>Projects listing</div>} />
    </Routes>
  </MemoryRouter>)
}

function prime(current: Project) {
  api.get.mockResolvedValue(current)
  api.members.mockResolvedValue(current.members)
  domains.list.mockResolvedValue([domain])
}

describe('ProjectDetailPage', () => {
  beforeEach(() => {
    api.get.mockReset()
    api.members.mockReset()
    api.remove.mockReset()
    api.restore.mockReset()
    domains.list.mockReset()
    api.remove.mockResolvedValue(undefined)
    prime(project())
  })

  it('renders sectioned project details, team, GitHub and permission-driven controls', async () => {
    renderPage()

    expect(await screen.findByRole('heading', { name: 'Overview' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Requirements' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Project team' })).toBeInTheDocument()
    expect(screen.getAllByText('Prof. R. Iyer').length).toBeGreaterThan(0)
    expect(screen.getByText(/Alex Thomas/)).toBeInTheDocument()
    expect(screen.getByText('GitHub panel: manage=true verify=false')).toBeInTheDocument()
    expect(screen.getByText('Contribution dashboard')).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Project review' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Edit project' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Edit team' })).toBeInTheDocument()
    expect(screen.getByText('Danger zone')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Remove project' })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Restore project' })).not.toBeInTheDocument()
  })

  it('hides controls that the server permissions do not grant', async () => {
    prime(project({
      permissions: { canManage: false, canReview: false, canVerifyContributions: false, canManageTeam: false, canContribute: false, canArchive: false, isCreator: false, isTeamLeader: false },
    }))
    renderPage()

    expect(await screen.findByText('GitHub panel: manage=false verify=false')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Edit project' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Edit team' })).not.toBeInTheDocument()
    expect(screen.queryByRole('heading', { name: 'Project review' })).not.toBeInTheDocument()
    expect(screen.queryByText('Danger zone')).not.toBeInTheDocument()
  })

  it('requires the exact project name before confirming removal and updates the listing', async () => {
    const user = userEvent.setup()
    renderPage()

    await user.click(await screen.findByRole('button', { name: 'Remove project' }))
    const dialog = screen.getByRole('dialog')
    expect(within(dialog).getByText('Alpha Platform')).toBeInTheDocument()
    expect(within(dialog).getByText(/soft removal/i)).toBeInTheDocument()

    const confirm = within(dialog).getByRole('button', { name: 'Remove project' })
    expect(confirm).toBeDisabled()

    await user.type(within(dialog).getByLabelText('Project name'), 'Alpha')
    expect(confirm).toBeDisabled()

    await user.type(within(dialog).getByLabelText('Project name'), ' Platform')
    expect(confirm).toBeEnabled()
    await user.click(confirm)

    await waitFor(() => expect(api.remove).toHaveBeenCalledWith(42))
    expect(await screen.findByText('Projects listing')).toBeInTheDocument()
  })

  it('shows removal errors inside the confirmation dialog', async () => {
    const user = userEvent.setup()
    api.remove.mockRejectedValue(new Error('Archive service unavailable'))
    renderPage()

    await user.click(await screen.findByRole('button', { name: 'Remove project' }))
    const dialog = screen.getByRole('dialog')
    await user.type(within(dialog).getByLabelText('Project name'), 'Alpha Platform')
    await user.click(within(dialog).getByRole('button', { name: 'Remove project' }))

    expect(await within(dialog).findByRole('alert')).toHaveTextContent('Archive service unavailable')
    expect(screen.getByRole('dialog')).toBeInTheDocument()
  })

  it('marks archived projects read-only and offers restore to authorized administrators', async () => {
    const user = userEvent.setup()
    const archived = project({
      status: 'ARCHIVED',
      archivedAt: '2026-02-01T12:00:00Z',
      archivedBy: 1,
      archivedFromStatus: 'ACTIVE',
      permissions: { canManage: false, canReview: false, canVerifyContributions: false, canManageTeam: false, canContribute: false, canArchive: true, isCreator: false, isTeamLeader: false },
    })
    prime(archived)
    api.restore.mockResolvedValue({ ...archived, status: 'ACTIVE', archivedAt: null, archivedBy: null, archivedFromStatus: null })
    renderPage()

    expect(await screen.findByText(/This project is archived since/)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Edit project' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Request to join' })).not.toBeInTheDocument()
    expect(screen.getByText('GitHub panel: manage=false verify=false')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'Restore project' }))
    await waitFor(() => expect(api.restore).toHaveBeenCalledWith(42))
    expect(await screen.findByText('Project restored. Normal project actions are available again.')).toBeInTheDocument()
  })
})
