import { Navigate } from 'react-router-dom'
import type { ReactNode } from 'react'
import { useAuth } from '../app/useAuth'
import { LoadingState } from '../components/app/AppUI'

/**
 * URL access gate for management routes. The user's roles come from the
 * restored session, so nothing restricted renders while roles are still being
 * resolved; unauthorized roles receive a plain access-denied state.
 */
export default function RoleRoute({ allowed, children }: { allowed: string[]; children: ReactNode }) {
  const { user, isInitializing } = useAuth()
  if (isInitializing && !user) return <LoadingState label="Checking your access" />
  if (!user) return <Navigate to="/login" replace />
  if (!allowed.some((role) => user.roles.includes(role))) return <section className="app-page"><p className="app-eyebrow">ACCESS RESTRICTED</p><h1>Not available for this account</h1><p>Your account role does not have access to this area.</p></section>
  return children
}
