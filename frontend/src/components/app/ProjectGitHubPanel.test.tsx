import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { projectsApi } from '../../api/projects'
import type { GitHubActivity, GitHubContribution, GitHubContributionVerification, GitHubRepository } from '../../api/types'
import ProjectGitHubPanel from './ProjectGitHubPanel'

vi.mock('../../api/projects', () => ({
  projectsApi: {
    linkedRepositories: vi.fn(),
    accessibleRepositories: vi.fn(),
    activity: vi.fn(),
    contributionHistory: vi.fn(),
    verifyContribution: vi.fn(),
    rejectContribution: vi.fn(),
    refreshActivity: vi.fn(),
    linkRepository: vi.fn(),
    unlinkRepositoryById: vi.fn(),
  },
}))

const api = vi.mocked(projectsApi)

const repository: GitHubRepository = {
  id: 10,
  projectId: 1,
  githubRepoId: 1234,
  ownerLogin: 'kernel-org',
  repoName: 'alpha-repo',
  fullName: 'kernel-org/alpha-repo',
  htmlUrl: 'https://github.com/kernel-org/alpha-repo',
  visibility: 'PUBLIC',
  defaultBranch: 'main',
  language: 'TypeScript',
  linkedBy: 1,
  linkedAt: '2026-12-01T10:00:00Z',
  unlinkedAt: null,
  lastSyncedAt: '2026-12-01T10:00:00Z',
  syncStatus: 'SUCCESS',
  syncError: null,
}

function commit(overrides: Partial<GitHubContribution> = {}): GitHubContribution {
  return {
    id: 100,
    sha: 'a'.repeat(40),
    message: 'Fix the parser',
    url: 'https://github.com/kernel-org/alpha-repo/commit/' + 'a'.repeat(40),
    authorLogin: 'kernel-user',
    authorGithubId: 99,
    committedAt: '2026-12-01T10:00:00Z',
    kernelUserId: 5,
    repositoryId: 10,
    githubRepoId: 1234,
    repositoryFullName: 'kernel-org/alpha-repo',
    status: 'PENDING',
    verified: false,
    verifiedAt: null,
    verifierId: null,
    verifierName: null,
    rejectedAt: null,
    rejectionReason: null,
    decidedAt: null,
    ...overrides,
  }
}

function activity(commits: GitHubContribution[]): GitHubActivity {
  return {
    projectId: 1,
    generatedAt: '2026-12-06T10:00:00Z',
    recentCommits: commits,
    pullRequests: [],
    issues: [],
    contributors: [],
    languages: [],
    repositories: [],
    warnings: [],
  }
}

beforeEach(() => {
  vi.clearAllMocks()
  api.linkedRepositories.mockResolvedValue([repository])
  api.accessibleRepositories.mockResolvedValue([])
  api.activity.mockResolvedValue(activity([commit()]))
  api.contributionHistory.mockResolvedValue([])
})

describe('ProjectGitHubPanel commit verification', () => {
  it('hides Verify and Reject when the viewer cannot verify contributions', async () => {
    render(<ProjectGitHubPanel projectId={1} canManage={false} canVerify={false} />)
    expect(await screen.findByText('Fix the parser')).toBeInTheDocument()
    expect(screen.getByText('PENDING')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Verify' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Reject' })).not.toBeInTheDocument()
  })

  it('shows Verify and Reject only for pending commits when authorized', async () => {
    api.activity.mockResolvedValue(activity([
      commit({ id: 100 }),
      commit({ id: 101, sha: 'b'.repeat(40), message: 'Already verified', status: 'VERIFIED', verified: true }),
    ]))
    render(<ProjectGitHubPanel projectId={1} canManage={false} canVerify />)

    expect(await screen.findByText('Fix the parser')).toBeInTheDocument()
    expect(screen.getAllByRole('button', { name: 'Verify' })).toHaveLength(1)
    expect(screen.getAllByRole('button', { name: 'Reject' })).toHaveLength(1)
  })

  it('verifies a contribution through the API', async () => {
    const user = userEvent.setup()
    api.verifyContribution.mockResolvedValue(commit({ status: 'VERIFIED', verified: true }))
    render(<ProjectGitHubPanel projectId={1} canManage={false} canVerify />)

    await user.click(await screen.findByRole('button', { name: 'Verify' }))
    await waitFor(() => expect(api.verifyContribution).toHaveBeenCalledWith(1, 100))
    expect(await screen.findByText('Contribution verified.')).toBeInTheDocument()
  })

  it('requires and submits a rejection reason', async () => {
    const user = userEvent.setup()
    const prompt = vi.spyOn(window, 'prompt').mockReturnValue('Missing tests')
    api.rejectContribution.mockResolvedValue(commit({ status: 'REJECTED', rejectionReason: 'Missing tests' }))
    render(<ProjectGitHubPanel projectId={1} canManage={false} canVerify />)

    await user.click(await screen.findByRole('button', { name: 'Reject' }))
    await waitFor(() => expect(api.rejectContribution).toHaveBeenCalledWith(1, 100, 'Missing tests'))
    expect(await screen.findByText('Contribution rejected.')).toBeInTheDocument()
    prompt.mockRestore()
  })

  it('does not reject when the reason prompt is cancelled and reports empty reasons', async () => {
    const user = userEvent.setup()
    const prompt = vi.spyOn(window, 'prompt').mockReturnValue(null)
    render(<ProjectGitHubPanel projectId={1} canManage={false} canVerify />)

    await user.click(await screen.findByRole('button', { name: 'Reject' }))
    expect(api.rejectContribution).not.toHaveBeenCalled()

    prompt.mockReturnValue('   ')
    await user.click(screen.getByRole('button', { name: 'Reject' }))
    expect(await screen.findByText('A rejection reason is required.')).toBeInTheDocument()
    expect(api.rejectContribution).not.toHaveBeenCalled()
    prompt.mockRestore()
  })

  it('shows verifier, reason, and append-only history for decided commits', async () => {
    const user = userEvent.setup()
    api.activity.mockResolvedValue(activity([
      commit({
        status: 'REJECTED',
        rejectedAt: '2026-12-05T10:00:00Z',
        verifierId: 9,
        verifierName: 'Prof. R. Iyer',
        rejectionReason: 'Missing tests',
      }),
    ]))
    const history: GitHubContributionVerification[] = [
      { id: 2, contributionId: 100, decision: 'REJECTED', reason: 'Missing tests', verifierId: 9, verifierName: 'Prof. R. Iyer', commitSha: 'a'.repeat(40), decidedAt: '2026-12-05T10:00:00Z' },
    ]
    api.contributionHistory.mockResolvedValue(history)
    const { container } = render(<ProjectGitHubPanel projectId={1} canManage={false} canVerify={false} />)

    expect(await screen.findByText('Reason: Missing tests')).toBeInTheDocument()
    expect(screen.getByText('Prof. R. Iyer', { exact: false })).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'History' }))
    await waitFor(() => expect(api.contributionHistory).toHaveBeenCalledWith(1, 100))
    const historyList = await waitFor(() => {
      const list = container.querySelector('.app-decision-history')
      expect(list).not.toBeNull()
      return list as HTMLElement
    })
    expect(within(historyList).getByText('REJECTED')).toBeInTheDocument()
    expect(within(historyList).getByText('Missing tests')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Hide history' })).toBeInTheDocument()
  })

  it('surfaces API failures when verification is denied', async () => {
    const user = userEvent.setup()
    api.verifyContribution.mockRejectedValue(new Error('You do not have permission to verify contributions for this project'))
    render(<ProjectGitHubPanel projectId={1} canManage={false} canVerify />)

    await user.click(await screen.findByRole('button', { name: 'Verify' }))
    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('You do not have permission to verify contributions for this project')
  })
})
