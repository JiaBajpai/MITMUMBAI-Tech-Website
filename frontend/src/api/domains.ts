import { apiClient } from './client'
import type { Domain, DomainMember } from './types'

export const domainsApi = {
  list: (signal?: AbortSignal) => apiClient<Domain[]>('/domains', { signal }),
  get: (id: number, signal?: AbortSignal) => apiClient<Domain>(`/domains/${id}`, { signal }),
  leadDomains: (signal?: AbortSignal) => apiClient<Domain[]>('/domains/lead', { signal }),
  members: (domainId: number, signal?: AbortSignal) => apiClient<DomainMember[]>(`/domains/${domainId}/members`, { signal }),
}
