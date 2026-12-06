import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { domainsApi } from '../../api/domains'
import { projectsApi } from '../../api/projects'
import type { Project } from '../../api/types'
import ProjectsPage from './ProjectsPage'

vi.mock('../../api/projects', () => ({
  projectsApi: { list: vi.fn(), join: vi.fn(), create: vi.fn() },
}))
vi.mock('../../api/domains', () => ({
  domainsApi: { list: vi.fn() },
}))
vi.mock('../../app/useAuth', () => ({
  useAuth: () => ({ user: { id: 9, name: 'Reader', email: 'reader@kernel.ac.in', program: 'TECHNICAL', roles: ['STUDENT'] } }),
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
    solution: 'Server-rendered dashboards.',
    technologies: ['Java', 'Postgres'],
    requiredSkills: ['REST'],
    expectedMembers: 4,
    outcome: null,
    createdBy: 1,
    approvedBy: null,
    reviewComment: null,
    archivedAt: null,
    archivedBy: null,
    archivedFromStatus: null,
    createdAt: '2026-01-02T10:00:00Z',
    updatedAt: '2026-01-03T10:00:00Z',
    members: [{ id: 1, projectId: 42, userId: 1, role: 'OWNER', status: 'ACTIVE', reviewedBy: 1, createdAt: '2026-01-02T10:00:00Z' }],
    teamLeader: { id: 1, userId: 3, fullName: 'Prof. R. Iyer', kernelId: 'faculty@kernel.ac.in', role: 'LEADER', registered: true, createdAt: '2026-01-02T10:00:00Z' },
    teamMembers: [],
    permissions: { canManage: false, canReview: false, canVerifyContributions: false, canManageTeam: false, canContribute: false, canArchive: false, isCreator: false, isTeamLeader: false },
    ...overrides,
  }
}

function renderPage() {
  return render(<MemoryRouter><ProjectsPage /></MemoryRouter>)
}

describe('ProjectsPage', () => {
  beforeEach(() => {
    api.list.mockReset()
    api.join.mockReset()
    api.create.mockReset()
    domains.list.mockReset()
    api.list.mockResolvedValue([project()])
    domains.list.mockResolvedValue([domain])
  })

  it('renders project hierarchy, domain, status, team size and leader', async () => {
    renderPage()

    const card = await screen.findByRole('article')
    expect(within(card).getByRole('link', { name: 'Alpha Platform' })).toBeInTheDocument()
    expect(within(card).getByText('Backend')).toBeInTheDocument()
    expect(within(card).getByText('ACTIVE')).toBeInTheDocument()
    expect(within(card).getByText(/1 active \/ 4 expected/)).toBeInTheDocument()
    expect(within(card).getByText('Prof. R. Iyer')).toBeInTheDocument()
    expect(within(card).getByRole('button', { name: 'Request to join' })).toBeInTheDocument()
  })

  it('sends search, status and archived filters to the API', async () => {
    const user = userEvent.setup()
    renderPage()
    await screen.findByRole('link', { name: 'Alpha Platform' })

    await user.type(screen.getByLabelText('Search projects'), 'alpha')
    await waitFor(() => expect(api.list).toHaveBeenLastCalledWith(expect.objectContaining({ q: 'alpha' }), expect.any(AbortSignal)))

    await user.selectOptions(screen.getByLabelText('Status'), 'ACTIVE')
    await waitFor(() => expect(api.list).toHaveBeenLastCalledWith(expect.objectContaining({ status: 'ACTIVE' }), expect.any(AbortSignal)))

    await user.click(screen.getByRole('button', { name: 'View archived' }))
    await waitFor(() => expect(api.list).toHaveBeenLastCalledWith(expect.objectContaining({ status: 'ARCHIVED' }), expect.any(AbortSignal)))
    expect(screen.getByRole('button', { name: 'Back to active' })).toHaveAttribute('aria-pressed', 'true')

    await user.click(screen.getByRole('button', { name: 'Clear filters' }))
    await waitFor(() => expect(api.list).toHaveBeenLastCalledWith({}, expect.any(AbortSignal)))
  })

  it('shows a polished empty state when the API returns no projects', async () => {
    api.list.mockResolvedValue([])
    renderPage()

    expect(await screen.findByText('No projects yet')).toBeInTheDocument()
    expect(screen.getByText(/Projects created by the community/)).toBeInTheDocument()
  })

  it('shows an error state with a retry action', async () => {
    api.list.mockRejectedValue(new Error('Network down'))
    renderPage()

    expect(await screen.findByText('Could not load this information')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Try again/ })).toBeInTheDocument()
  })

  it('submits a membership request and refreshes the listing', async () => {
    const user = userEvent.setup()
    api.join.mockResolvedValue({ id: 9, projectId: 42, userId: 9, role: 'MEMBER', status: 'REQUESTED', reviewedBy: null, createdAt: '2026-01-04T10:00:00Z' })
    renderPage()

    await user.click(await screen.findByRole('button', { name: 'Request to join' }))

    await waitFor(() => expect(api.join).toHaveBeenCalledWith(42))
    expect(await screen.findByText('Membership request submitted for Alpha Platform.')).toBeInTheDocument()
  })

  it('hides the join action for an existing member', async () => {
    api.list.mockResolvedValue([project({
      members: [{ id: 2, projectId: 42, userId: 9, role: 'MEMBER', status: 'ACTIVE', reviewedBy: 1, createdAt: '2026-01-02T10:00:00Z' }],
    })])
    renderPage()

    const card = await screen.findByRole('article')
    expect(within(card).getAllByText('ACTIVE').length).toBeGreaterThan(0)
    expect(within(card).queryByRole('button', { name: 'Request to join' })).not.toBeInTheDocument()
  })
})
