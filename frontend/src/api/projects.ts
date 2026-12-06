import { apiClient, jsonBody } from './client'
import type { GitHubActivity, GitHubAnalytics, GitHubContribution, GitHubContributionVerification, GitHubRepository, Project, ProjectMembership, ProjectRequest, ProjectTeamRequest } from './types'

export interface ProjectFilters { domainId?: number; status?: string; program?: string; q?: string }
function query(filters: ProjectFilters) {
  const params = new URLSearchParams()
  Object.entries(filters).forEach(([key, value]) => { if (value !== undefined && value !== '') params.set(key, String(value)) })
  return params.size ? `?${params}` : ''
}

export const projectsApi = {
  list: (filters: ProjectFilters = {}, signal?: AbortSignal) => apiClient<Project[]>(`/projects${query(filters)}`, { signal }),
  get: (id: number, signal?: AbortSignal) => apiClient<Project>(`/projects/${id}`, { signal }),
  members: (id: number, signal?: AbortSignal) => apiClient<ProjectMembership[]>(`/projects/${id}/members`, { signal }),
  create: (request: ProjectRequest) => apiClient<Project>('/projects', { method: 'POST', body: jsonBody(request) }),
  update: (id: number, request: Partial<ProjectRequest>) => apiClient<Project>(`/projects/${id}`, { method: 'PATCH', body: jsonBody(request) }),
  review: (id: number, decision: string, comment?: string) => apiClient<Project>(`/projects/${id}/review`, { method: 'POST', body: jsonBody({ decision, comment }) }),
  join: (id: number) => apiClient<ProjectMembership>(`/projects/${id}/join`, { method: 'POST' }),
  approve: (id: number, userId: number) => apiClient<ProjectMembership>(`/projects/${id}/members/${userId}/approve`, { method: 'POST' }),
  reject: (id: number, userId: number) => apiClient<ProjectMembership>(`/projects/${id}/members/${userId}/reject`, { method: 'POST' }),
  removeMember: (id: number, userId: number) => apiClient<void>(`/projects/${id}/members/${userId}`, { method: 'DELETE' }),
  leave: (id: number) => apiClient<void>(`/projects/${id}/leave`, { method: 'DELETE' }),
  remove: (id: number) => apiClient<void>(`/projects/${id}`, { method: 'DELETE' }),
  restore: (id: number) => apiClient<Project>(`/projects/${id}/restore`, { method: 'POST' }),
  linkedRepository: (id: number, signal?: AbortSignal) => apiClient<GitHubRepository>(`/projects/${id}/github/repository`, { signal }),
  linkedRepositories: (id: number, signal?: AbortSignal) => apiClient<GitHubRepository[]>(`/projects/${id}/github/repositories`, { signal }),
  accessibleRepositories: (signal?: AbortSignal) => apiClient<GitHubRepository[]>('/me/github/repositories', { signal }),
  linkRepository: (id: number, githubRepoId: number) => apiClient<GitHubRepository>(`/projects/${id}/github/repositories`, { method: 'POST', body: jsonBody({ githubRepoId }) }),
  unlinkRepository: (id: number) => apiClient<void>(`/projects/${id}/github/repository`, { method: 'DELETE' }),
  unlinkRepositoryById: (id: number, linkId: number) => apiClient<void>(`/projects/${id}/github/repositories/${linkId}`, { method: 'DELETE' }),
  contributions: (id: number, signal?: AbortSignal) => apiClient<GitHubContribution[]>(`/projects/${id}/github/contributions`, { signal }),
  verifyContribution: (projectId: number, contributionId: number, reason?: string) => apiClient<GitHubContribution>(`/projects/${projectId}/github/contributions/${contributionId}/verify`, { method: 'POST', body: jsonBody({ reason: reason || undefined }) }),
  rejectContribution: (projectId: number, contributionId: number, reason: string) => apiClient<GitHubContribution>(`/projects/${projectId}/github/contributions/${contributionId}/reject`, { method: 'POST', body: jsonBody({ reason }) }),
  contributionHistory: (projectId: number, contributionId: number, signal?: AbortSignal) => apiClient<GitHubContributionVerification[]>(`/projects/${projectId}/github/contributions/${contributionId}/history`, { signal }),
  updateTeam: (id: number, request: ProjectTeamRequest) => apiClient<Project>(`/projects/${id}/team`, { method: 'PUT', body: jsonBody(request) }),
  activity: (id: number, signal?: AbortSignal) => apiClient<GitHubActivity>(`/projects/${id}/github/activity`, { signal }),
  refreshActivity: (id: number) => apiClient<GitHubActivity>(`/projects/${id}/github/activity/refresh`, { method: 'POST' }),
  analytics: (id: number, days: number, signal?: AbortSignal) => apiClient<GitHubAnalytics>(`/projects/${id}/github/analytics?days=${days}`, { signal }),
  refreshAnalytics: (id: number, days: number) => apiClient<GitHubAnalytics>(`/projects/${id}/github/analytics/refresh?days=${days}`, { method: 'POST' }),
}
